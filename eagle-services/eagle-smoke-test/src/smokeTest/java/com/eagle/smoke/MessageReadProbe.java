package com.eagle.smoke;

import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Statement;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static com.eagle.smoke.MultiTenancySmokeTest.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/** 在事务外持有一条消息的行锁，确认两个独立后端都进入等待后再放行。 */
final class MessageReadProbe {
    private MessageReadProbe() {}

    static void verify(List<URI> systems, String alpha, String beta) throws Exception {
        long account = jwtPayload(alpha).path("id").asLong();
        assertThat(account).isPositive();
        URI first = systems.getFirst();
        URI second = systems.getLast();
        send(HTTP, patch(first, alpha, "read-all"), 200);
        assertThat(unread(first, alpha)).isZero();
        try (var observer = SERVICES.systemDatabase(); var sql = observer.createStatement()) {
            long other = insert(sql, account + 10000, "t-alpha");
            long differentTenant = insert(sql, account, "t-beta");
            assertError(first, alpha, other, 400, 30502);
            assertError(first, alpha, differentTenant, 404, 30501);
            assertError(first, alpha, -1L, 404, 30501);
            long betaCount = unread(second, beta);
            assertThat(betaCount).isPositive();
            for (String pattern : List.of("one-one", "one-all", "all-one")) {
                long id = insert(sql, account, "t-alpha");
                assertThat(unread(second, alpha)).isOne();
                String single = id + "/read";
                var left = patch(first, alpha, pattern.startsWith("all") ? "read-all" : single).build();
                var right = patch(second, alpha, pattern.endsWith("all") ? "read-all" : single).build();
                try (var gate = SERVICES.systemDatabase(); var lock = gate.createStatement()) {
                    gate.setAutoCommit(false);
                    lock.execute("select id from user_message where id=" + id + " for update");
                    var one = HTTP.sendAsync(left, HttpResponse.BodyHandlers.ofString());
                    awaitBlocked(sql, 1);
                    var two = HTTP.sendAsync(right, HttpResponse.BodyHandlers.ofString());
                    awaitBlocked(sql, 2);
                    gate.commit();
                    var a = one.get(10, TimeUnit.SECONDS);
                    var b = two.get(10, TimeUnit.SECONDS);
                    assertThat(a.statusCode()).isEqualTo(200);
                    assertThat(b.statusCode()).isEqualTo(200);
                    if (pattern.startsWith("all")) {
                        assertThat(json(a).path("updated").asInt()).isOne();
                    } else if (pattern.endsWith("all")) {
                        assertThat(json(b).path("updated").asInt()).isZero();
                    }
                }
                send(HTTP, patch(second, alpha, single), 200);
                assertThat(unread(first, alpha)).isZero();
                assertThat(unread(second, beta)).isEqualTo(betaCount);
                try (var rows = sql.executeQuery("select is_read,version from user_message where id=" + id)) {
                    assertThat(rows.next()).isTrue();
                    assertThat(rows.getBoolean(1)).isTrue();
                    assertThat(rows.getLong(2)).isOne();
                }
                System.out.printf("V08 replicas=%d blocked=2 pattern=%s responses=200,200 unread=1,0 version=1%n",
                        systems.size(), pattern);
            }
            assertError(second, alpha, other, 400, 30502);
            try (var rows = sql.executeQuery("select count(*) from user_message where not is_read and id in ("
                    + other + "," + differentTenant + ")")) {
                assertThat(rows.next()).isTrue();
                assertThat(rows.getInt(1)).isEqualTo(2);
            }
        }
    }

    private static void awaitBlocked(Statement sql, int count) {
        await().atMost(Duration.ofSeconds(5)).pollInterval(Duration.ofMillis(30)).until(() -> {
            try (var rows = sql.executeQuery("""
                    select count(distinct pid) from pg_stat_activity
                    where datname=current_database() and wait_event_type='Lock' and lower(query) like '%user_message%'
                    """)) {
                return rows.next() && rows.getInt(1) == count;
            }
        });
    }

    private static long insert(Statement sql, long user, String tenant) throws Exception {
        try (var insert = sql.getConnection().prepareStatement("""
                insert into user_message(tenant_id,user_id,is_read,category,title,content,create_time,version)
                values(?,?,false,'SYSTEM','read-probe','fixture',localtimestamp,0) returning id
                """)) {
            insert.setString(1, tenant);
            insert.setLong(2, user);
            try (var rows = insert.executeQuery()) {
                assertThat(rows.next()).isTrue();
                return rows.getLong(1);
            }
        }
    }

    private static void assertError(URI service, String token, long id, int status, int code) throws Exception {
        var response = send(HTTP, patch(service, token, id + "/read"), status);
        assertThat(json(response).path("errorCode").asInt()).isEqualTo(code);
    }

    private static HttpRequest.Builder patch(URI service, String token, String path) {
        return authorized(service, "/messages/" + path, token).method("PATCH", HttpRequest.BodyPublishers.noBody());
    }

    private static long unread(URI service, String token) throws Exception {
        return json(send(HTTP, authorized(service, "/messages/unread-count", token), 200)).path("count").asLong();
    }
}
