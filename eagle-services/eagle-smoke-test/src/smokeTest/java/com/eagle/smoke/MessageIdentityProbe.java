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
        } finally {
            socket.abort();
        }
    }

    private static void publish(ProductionServices cluster, Map<String, Object> body) throws Exception {
        var call = request(cluster.rabbitManagement(), "/api/exchanges/%2F/" + EXCHANGE + "/publish")
                .version(HttpClient.Version.HTTP_1_1).header("Authorization", cluster.rabbitManagementAuthorization());
        var delivery = postJson(call, Map.of("properties", Map.of("content_type", "application/json"),
                "routing_key", "send", "payload", JSON.writeValueAsString(body), "payload_encoding", "string"));
        assertThat(json(send(HTTP, delivery, 200)).path("routed").asBoolean()).isTrue();
    }
}
