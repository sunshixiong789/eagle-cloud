package com.eagle.smoke;

import java.net.URI;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import static com.eagle.smoke.MultiTenancySmokeTest.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

final class ScheduledAnnouncementProbe {
    private static final String ADMIN = "/admin/announcements";
    private static final String LIST = "/announcements";
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    static List<URI> verify(List<URI> nodes, String admin, String alpha, String beta) throws Exception {
        var primary = nodes.getFirst();
        var writer = nodes.getLast();
        var frames = new CopyOnWriteArrayList<String>();
        var socket = connectStomp(primary, alpha, frames, "/ws-stomp");
        try {
            await().atMost(Duration.ofSeconds(6)).until(() -> frames.stream().anyMatch(f -> f.startsWith("CONNECTED")));
            socket.sendText("SUBSCRIBE\nid:scheduled\ndestination:/topic/tenants/t-alpha/announcements\n\n\u0000", true)
                    .get(4, TimeUnit.SECONDS);
            var due = LocalDateTime.now(ZONE).withNano(0).plusSeconds(9);
            schedule(writer, admin, "future", "ALL", due);
            schedule(writer, admin, "targeted", "ROLE", due);
            long removed = schedule(writer, admin, "withdrawn", "ALL", due);
            send(HTTP, authorized(writer, ADMIN + "/" + removed, admin).header("X-Tenant-Id", "t-alpha").DELETE(), 200);
            for (var node : nodes) {
                assertThat(send(HTTP, authorized(node, LIST, alpha), 200).body()).doesNotContain("schedule-probe");
            }
            send(HTTP, authorized(primary, LIST + "/read-all", alpha).POST(HttpRequest.BodyPublishers.noBody()), 200);
            assertThat(LocalDateTime.now(ZONE)).isBefore(due);
            while (LocalDateTime.now(ZONE).isBefore(due.minusNanos(100_000_000))) {
                assertThat(frames.stream().noneMatch(f -> f.contains("schedule-probe"))).isTrue();
                Thread.sleep(40);
            }
            await().atMost(Duration.ofSeconds(2)).until(() -> !LocalDateTime.now(ZONE).isBefore(due));
            verifyVisible(primary, alpha, beta);
            await().atMost(Duration.ofSeconds(8)).until(() -> frames.stream().anyMatch(f -> f.contains("future-schedule-probe")));
            if (nodes.size() == 2) {
                schedule(writer, admin, "restart", "ALL", LocalDateTime.now(ZONE).plusSeconds(6));
                if (SERVICES instanceof ProductionServices cluster) {
                    writer = cluster.restartSystemPeer();
                } else {
                    var mono = (MonolithServices) SERVICES;
                    mono.stopWriter();
                    writer = mono.startPeer();
                }
                nodes = List.of(primary, writer);
                await().atMost(Duration.ofSeconds(10)).until(() -> frames.stream().anyMatch(f -> f.contains("restart-schedule-probe")));
                assertThat(send(HTTP, authorized(writer, LIST, alpha), 200).body()).contains("restart-schedule-probe");
            }
            Thread.sleep(2100);
            assertThat(frames.stream().filter(f -> f.contains("schedule-probe")).count()).isEqualTo(nodes.size());
            assertThat(frames.stream().noneMatch(f -> f.contains("targeted-schedule-probe")
                    || f.contains("withdrawn-schedule-probe"))).isTrue();
            verifyAudience(primary, writer, admin, alpha, beta, frames);
            verifyLatePublications(primary, writer, admin, alpha, frames);
            System.out.printf("S04 replicas=%d notifications=%d early=0%n", nodes.size(), nodes.size());
            return nodes;
        } finally {
            socket.abort();
        }
    }

    private static void verifyLatePublications(URI primary, URI writer, String admin, String alpha,
                                               List<String> frames) throws Exception {
        var now = LocalDateTime.now(ZONE).withNano(0);
        for (var end : List.of(now.minusHours(1), now)) {
            var body = Map.of("title", "expired-t08", "content", "expired-t08", "category", "SYSTEM",
                    "targetType", "ALL", "publishTime", now.minusHours(2).toString(), "expireTime", end.toString());
            var request = postJson(authorized(writer, ADMIN, admin).header("X-Tenant-Id", "t-alpha"), body);
            assertThat(HTTP.send(request.build(), java.net.http.HttpResponse.BodyHandlers.ofString()).statusCode())
                    .isBetween(400, 499);
        }
        var start = now.minusMinutes(1);
        schedule(writer, admin, "initial", "ALL", start);
        send(HTTP, authorized(primary, LIST + "/read-all", alpha).POST(HttpRequest.BodyPublishers.noBody()), 200);
        schedule(writer, admin, "same", "ALL", start);
        schedule(writer, admin, "late", "ALL", start.minusMinutes(1));
        await().atMost(Duration.ofSeconds(8)).until(() -> frames.stream()
                .filter(s -> s.contains("same-schedule-probe") || s.contains("late-schedule-probe")).count() == 2);
        assertThat(frames).noneMatch(s -> s.contains("expired-t08"));
        assertThat(json(send(HTTP, authorized(primary, LIST + "/unread-count", alpha), 200))
                .path("count").asLong()).isEqualTo(2);
        assertThat(json(send(HTTP, authorized(primary, LIST, alpha), 200)).valueStream()
                .filter(item -> !item.path("isRead").asBoolean()).count()).isEqualTo(2);
        System.out.println("T08 expiredFrames=0 T09 sameTimeAndLateUnread=2");
    }

    private static void verifyAudience(URI primary, URI writer, String admin, String alpha, String beta,
                                       List<String> frames) throws Exception {
        Map<String, Object> body = new java.util.HashMap<>(Map.of("title", "audience-invalid", "content", "test",
                "category", "SYSTEM", "targetType", "ROLE"));
        for (var filter : List.of(Map.of(), Map.of("roles", List.of()), Map.of("roles", List.of("admin", " ")),
                Map.of("roles", List.of(" admin")), Map.of("tags", List.of("vip")))) {
            if (filter.containsKey("tags")) {
                body.put("targetType", "TAG");
            }
            if (!filter.isEmpty()) {
                body.put("targetFilter", filter);
            }
            var req = postJson(authorized(writer, ADMIN, admin).header("X-Tenant-Id", "t-alpha"), body);
            var result = HTTP.send(req.build(), java.net.http.HttpResponse.BodyHandlers.ofString());
            assertThat(result.statusCode()).as(result.body()).isBetween(400, 499);
        }
        try (var db = SERVICES.systemDatabase(); var stmt = db.createStatement();
             var rows = stmt.executeQuery("select count(*) from announcement where title='audience-invalid'")) {
            assertThat(rows.next()).isTrue();
            assertThat(rows.getLong(1)).isZero();
        }
        body.put("title", "audience-admin");
        body.put("targetType", "ROLE");
        body.put("targetFilter", Map.of("roles", List.of("admin")));
        send(HTTP, postJson(authorized(writer, ADMIN, admin).header("X-Tenant-Id", "t-alpha"), body), 200);
        await().atMost(Duration.ofSeconds(8)).untilAsserted(() ->
                assertThat(send(HTTP, authorized(primary, LIST, alpha), 200).body()).contains("audience-admin"));
        assertThat(send(HTTP, authorized(primary, LIST, beta), 200).body()).doesNotContain("audience-admin");
        Thread.sleep(1200);
        assertThat(frames.stream().noneMatch(f -> f.contains("audience-"))).isTrue();
        System.out.println("S11 rejected=5 persistedInvalid=0 targetedBroadcast=0");
    }

    private static void verifyVisible(URI node, String alpha, String beta) throws Exception {
        var result = send(HTTP, authorized(node, LIST, alpha), 200);
        assertThat(result.body()).contains("future-schedule-probe").doesNotContain("withdrawn-schedule-probe", "targeted-schedule-probe");
        assertThat(json(send(HTTP, authorized(node, LIST + "/unread-count", alpha), 200)).path("count").asLong()).isOne();
        assertThat(send(HTTP, authorized(node, LIST, beta), 200).body()).doesNotContain("schedule-probe");
    }

    private static long schedule(URI node, String admin, String label, String type, LocalDateTime due) throws Exception {
        Map<String, Object> body = new java.util.HashMap<>(Map.of(
                "title", label + "-schedule-probe", "content", label + "-schedule-probe-body",
                "category", "SYSTEM", "targetType", type, "publishTime", due.toString(),
                "expireTime", due.plusMinutes(4).toString()));
        if ("ROLE".equals(type)) {
            body.put("targetFilter", Map.of("roles", List.of("user")));
        }
        return json(send(HTTP, postJson(authorized(node, ADMIN, admin).header("X-Tenant-Id", "t-alpha"),
                body), 200)).path("id").asLong();
    }
}
