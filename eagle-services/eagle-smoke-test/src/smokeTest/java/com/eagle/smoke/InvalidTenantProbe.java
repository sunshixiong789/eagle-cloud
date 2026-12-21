package com.eagle.smoke;

import tools.jackson.databind.json.JsonMapper;

import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.eagle.smoke.MultiTenancySmokeTest.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/** 仅在一次性多租户三服务集群中暂停隔离表。 */
final class InvalidTenantProbe {
    private static final String EXCHANGE = "prod_eagle_auth_events";
    private static final String DLQ = EXCHANGE + ".system_account_registered.dlq";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    static void verify(ProductionServices cluster) throws Exception {
        String marker = "private tenant " + UUID.randomUUID();
        var event = UUID.randomUUID();
        String invalid = JSON.writeValueAsString(Map.of("eventId", event, "accountId", 910001L,
                "username", "quarantine-probe", "tenantId", marker));
        String global = JSON.writeValueAsString(Map.of("eventId", event, "accountId", 910001L,
                "username", "quarantine-probe"));
        try (var db = cluster.systemDatabase(); var sql = db.createStatement()) {
            sql.execute("alter table sys_amqp_quarantine rename to smoke_quarantine_unavailable");
            try {
                publish(cluster, event, invalid, Map.of());
                await().atMost(Duration.ofSeconds(65)).untilAsserted(() -> {
                    var stats = json(send(HTTP, rabbit(cluster, "/api/queues/%2F/" + DLQ), 200));
                    assertThat(stats.path("consumers").asInt()).isZero();
                    assertThat(stats.path("messages_ready").asInt()).isOne();
                });
                assertThat(cluster.systemLogs().lines().filter(s -> s.contains("死信隔离失败")).count()).isEqualTo(3);
                assertThat(cluster.systemLogs().contains(marker)).isFalse();
                var other = UUID.randomUUID();
                publish(cluster, other, JSON.writeValueAsString(Map.of("eventId", other, "accountId", 910002L,
                        "username", "global-probe")), Map.of());
                await().atMost(Duration.ofSeconds(20)).until(() -> {
                    try (var row = sql.executeQuery("select 1 from sys_user where account_id=910002")) {
                        return row.next();
                    }
                });
            } finally {
                sql.execute("alter table smoke_quarantine_unavailable rename to sys_amqp_quarantine");
            }
            cluster.restartSystem();
            publish(cluster, event, invalid, Map.of());
            publish(cluster, event, global, Map.of("X-Tenant-Id", marker));
            publish(cluster, event, marker, Map.of());
            try (var lookup = db.prepareStatement("""
                    select count(*) from sys_amqp_quarantine
                    where queue_name=? and payload=convert_to(?,'UTF8') and resolved_at is null
                    """)) {
                lookup.setString(1, DLQ);
                for (var payload : List.of(invalid, global, marker)) {
                    lookup.setString(2, payload);
                    await().atMost(Duration.ofSeconds(70)).until(() -> {
                        try (var row = lookup.executeQuery()) {
                            return row.next() && row.getInt(1) == 1;
                        }
                    });
                }
            }
            try (var rows = sql.executeQuery("select 1 from sys_user where account_id=910001")) {
                assertThat(rows.next()).isFalse();
            }
            publish(cluster, event, global, Map.of());
            await().atMost(Duration.ofSeconds(20)).until(() -> {
                try (var rows = sql.executeQuery("select count(*) from sys_user where account_id=910001")) {
                    return rows.next() && rows.getInt(1) == 1;
                }
            });
            try (var resolve = db.prepareStatement("""
                    select sys_resolve_account_quarantine(fingerprint, ?, 910001::bigint)
                    from sys_amqp_quarantine where payload=convert_to(?,'UTF8')
                    """)) {
                resolve.setObject(1, event);
                resolve.setString(2, invalid);
                try (var row = resolve.executeQuery()) {
                    assertThat(row.next() && row.getBoolean(1)).isTrue();
                    assertThat(row.next()).isFalse();
                }
            }
            assertThat(cluster.systemLogs().contains(marker)).isFalse();
            System.out.println("T05 quarantine=3 failures=3 corrected=1 leaked=0");
        }
    }

    private static HttpRequest.Builder rabbit(ProductionServices cluster, String path) {
        return request(cluster.rabbitManagement(), path).version(HttpClient.Version.HTTP_1_1)
                .header("Authorization", cluster.rabbitManagementAuthorization());
    }

    private static void publish(ProductionServices cluster, UUID id, String payload, Map<String, String> headers)
            throws Exception {
        var request = postJson(rabbit(cluster, "/api/exchanges/%2F/" + EXCHANGE + "/publish"), Map.of(
                "properties", Map.of("content_type", "application/json", "message_id", id.toString(), "headers", headers),
                "routing_key", "account.registered", "payload", payload, "payload_encoding", "string"));
        assertThat(json(send(HTTP, request, 200)).path("routed").asBoolean()).isTrue();
    }
}
