package com.eagle.smoke;

import tools.jackson.databind.json.JsonMapper;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.Executors;

import static com.eagle.smoke.MultiTenancySmokeTest.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/** 用独立投递验证来源标识、最终隔离和提交后通知。 */
final class MessageIdentityProbe {
    private static final String EXCHANGE = "prod_user_message_send";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    static void verify(ProductionServices cluster, String token, long userId) throws Exception {
        var frames = new CopyOnWriteArrayList<String>();
        var socket = connectStomp(cluster.system(), token, frames, "/ws-stomp");
        try (var db = cluster.systemDatabase(); var sql = db.createStatement()) {
            await().atMost(Duration.ofSeconds(8)).until(() -> frames.stream().anyMatch(f -> f.startsWith("CONNECTED")));
            socket.sendText("SUBSCRIBE\nid:inbox\ndestination:/user/queue/messages\n\n\u0000", true)
                    .get(5, TimeUnit.SECONDS);
            var body = new HashMap<String, Object>(Map.of("tenantId", "t-alpha", "userId", userId,
                    "title", "receipt-t16", "content", "test", "category", "SYSTEM"));
            for (String value : List.of("omitted", "", "  ")) {
                if (!value.equals("omitted")) {
                    body.put("eventId", value);
                }
                publish(cluster, body);
            }
            await().atMost(Duration.ofSeconds(80)).until(() -> {
                try (var r = sql.executeQuery("select count(*) from sys_amqp_quarantine where queue_name='"
                        + EXCHANGE + ".system_user_message_send.dlq'")) {
                    return r.next() && r.getInt(1) == 3;
                }
            });
            try (var r = sql.executeQuery("select count(*) from user_message where title='receipt-t16'")) {
                assertThat(r.next() && r.getLong(1) == 0).isTrue();
            }
            var source = UUID.randomUUID().toString();
            body.put("eventId", source);
            publish(cluster, body);
            publish(cluster, body);
            body.remove("eventId");
            body.put("bizKey", "event:" + source);
            publish(cluster, body);
            await().atMost(Duration.ofSeconds(20)).until(() -> frames.stream().anyMatch(f -> f.contains("receipt-t16")));
            await().during(Duration.ofSeconds(2)).atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
                try (var r = sql.executeQuery("select biz_key from user_message where tenant_id='t-alpha' and title='receipt-t16'")) {
                    assertThat(r.next()).isTrue();
                    assertThat(r.getString(1)).isEqualTo("event:" + source);
                    assertThat(r.next()).isFalse();
                }
                assertThat(frames.stream().filter(f -> f.contains("receipt-t16")).count()).isOne();
            });
            System.out.println("T16 quarantined=3 validDeliveries=3 rows=1 notifications=1");
            verifyConflicts(cluster, userId, frames, sql);
        } finally {
            socket.abort();
        }
    }

    private static void verifyConflicts(ProductionServices cluster, long user, List<String> frames,
                                        java.sql.Statement sql) throws Exception {
        String batch = "private-u10-key";
        Map<String, Object> first = Map.of("tenantId", "t-alpha", "userId", user, "bizKey", batch + ":" + user,
                "category", "TRADE", "title", "receipt-u10", "content", "private-u10-body");
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var barrier = new java.util.concurrent.CyclicBarrier(8);
            var sends = new java.util.ArrayList<java.util.concurrent.Future<Boolean>>();
            for (int i = 0; i < 8; i++) {
                sends.add(pool.submit(() -> {
                    barrier.await(10, TimeUnit.SECONDS);
                    publish(cluster, first);
                    return true;
                }));
            }
            for (var result : sends) {
                assertThat(result.get(20, TimeUnit.SECONDS)).isTrue();
            }
        }
        await().atMost(Duration.ofSeconds(20)).until(() -> frames.stream().anyMatch(f -> f.contains("receipt-u10")));
        long other = user + 1000;
        var second = new HashMap<>(first);
        second.put("userId", other);
        second.put("bizKey", batch + ":" + other);
        publish(cluster, second);
        publish(cluster, second);
        var fields = Map.of("userId", (Object) other, "category", "SYSTEM", "title", "changed", "content", "changed");
        for (var entry : fields.entrySet()) {
            var conflict = new HashMap<>(first);
            conflict.put("eventId", "u10-" + entry.getKey());
            conflict.put(entry.getKey(), entry.getValue());
            publish(cluster, conflict);
            publish(cluster, conflict);
        }
        await().atMost(Duration.ofSeconds(40)).during(Duration.ofSeconds(2)).untilAsserted(() -> {
            try (var rows = sql.executeQuery("""
                    select count(*), count(distinct user_id),
                        count(*) filter (where category='TRADE' and title='receipt-u10' and content='private-u10-body'
                            and biz_key='private-u10-key:' || user_id)
                    from user_message where tenant_id='t-alpha' and biz_key like 'private-u10-key:%'
                    """)) {
                assertThat(rows.next()).isTrue();
                for (int i = 1; i <= 3; i++) assertThat(rows.getInt(i)).isEqualTo(2);
            }
            try (var rows = sql.executeQuery("""
                    select count(*), count(*) filter (where failure_kind='INTENT_CONFLICT')
                    from user_message_failure where tenant_id='t-alpha'
                    """)) {
                assertThat(rows.next()).isTrue();
                assertThat(rows.getInt(1)).isEqualTo(4);
                assertThat(rows.getInt(2)).isEqualTo(4);
            }
            assertThat(frames.stream().filter(f -> f.contains("receipt-u10")).count()).isOne();
        });
        System.out.println("U10 concurrent=8 recipients=2 conflicts=4 repeated=4 notificationsForFirst=1");
    }

    private static void publish(ProductionServices cluster, Map<String, Object> body) throws Exception {
        var call = request(cluster.rabbitManagement(), "/api/exchanges/%2F/" + EXCHANGE + "/publish")
                .version(HttpClient.Version.HTTP_1_1).header("Authorization", cluster.rabbitManagementAuthorization());
        var delivery = postJson(call, Map.of("properties", Map.of("content_type", "application/json"),
                "routing_key", "send", "payload", JSON.writeValueAsString(body), "payload_encoding", "string"));
        assertThat(json(send(HTTP, delivery, 200)).path("routed").asBoolean()).isTrue();
    }
}
