package com.eagle.smoke;

import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/** 只使用容器测试库，按最后一次重试注入缺字段事件，复核持久化失败、纠正、审计及业务结果。 */
final class AccountReplayProbe {

    private static final long ACCOUNT = 920005L;
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private AccountReplayProbe() {}

    static void run(TenantSmokeEnvironment environment) throws Exception {
        try (Connection auth = environment.authDatabase(); Connection system = environment.systemDatabase();
             var stmt = auth.createStatement()) {
            stmt.executeUpdate("""
                    INSERT INTO auth_account (id, create_time, version, status, username, password)
                    VALUES (920005, now(), 0, 'ACTIVE', 'smoke-replay', 'test-fixture')
                    """);
            verify(auth, system, true, environment instanceof MonolithServices);
            if (environment instanceof MonolithServices) {
                verifyCorruptSource(auth, system);
                assertThat(environment.applicationLogs().stream().noneMatch(log -> log.contains("private-outbox-marker")))
                        .isTrue();
            }
            assertThat(stmt.executeUpdate("DELETE FROM auth_account WHERE id=920005")).isOne();
            verify(auth, system, false, environment instanceof MonolithServices);
        }
    }

    static void verifyProfiles(URI gateway, String admin) throws Exception {
        for (String variant : java.util.List.of("only", "both", "legacy")) {
            String username = "profile-" + variant;
            Map<String, String> body = new HashMap<>(Map.of("username", username, "password", "Test-" + UUID.randomUUID()));
            if (!"legacy".equals(variant)) {
                body.put("name", "验收姓名");
            }
            if (!"only".equals(variant)) {
                body.put("nickname", "验收昵称");
            }
            var request = MultiTenancySmokeTest.authorized(gateway, "/accounts", admin);
            var response = MultiTenancySmokeTest.send(MultiTenancySmokeTest.HTTP,
                    MultiTenancySmokeTest.postJson(request, body), 201);
            long account = JSON.readTree(response.body()).path("accountId").asLong();
            assertThat(account).isPositive();
            try (var db = MultiTenancySmokeTest.SERVICES.systemDatabase();
                 var read = db.prepareStatement("select name,nickname from sys_user where account_id=?")) {
                read.setLong(1, account);
                await().atMost(Duration.ofSeconds(40)).untilAsserted(() -> {
                    try (var rows = read.executeQuery()) {
                        assertThat(rows.next()).isTrue();
                        assertThat(rows.getString(1)).isEqualTo(body.get("name"));
                        assertThat(rows.getString(2)).isEqualTo(body.get("nickname"));
                        assertThat(rows.next()).isFalse();
                    }
                });
            }
        }
        System.out.println("S10 profiles=3");
    }

    private static void verifyCorruptSource(Connection auth, Connection system) throws Exception {
        String id = UUID.randomUUID().toString();
        try (var insert = auth.prepareStatement("""
                INSERT INTO outbox_record (id, status, record_key, record_type, payload, created_at,
                    next_retry_at, failure_count, partition_no, handler_id)
                VALUES (?, 'NEW', 'account-920005', 'com.eagle.auth.core.domain.event.AccountRegisteredEvent',
                    'private-outbox-marker', now(), now(), 0, (SELECT min(partition_number) FROM outbox_partition),
                    'auth.account.registered')
                """)) {
            insert.setString(1, id);
            assertThat(insert.executeUpdate()).isOne();
        }
        await().atMost(Duration.ofSeconds(45)).untilAsserted(() -> assertThat(status(auth, id)).isEqualTo("FAILED"));
        try (var query = auth.prepareStatement("""
                SELECT failure_count, failure_reason, payload='private-outbox-marker'
                FROM outbox_record WHERE id=?
                """)) {
            query.setString(1, id);
            try (var row = query.executeQuery()) {
                assertThat(row.next()).isTrue();
                assertThat(row.getInt(1)).isOne();
                assertThat(row.getString(2)).isEqualTo("MALFORMED_PAYLOAD");
                assertThat(row.getBoolean(3)).isTrue();
            }
        }
        var operation = UUID.randomUUID();
        var event = UUID.randomUUID();
        try (var restore = auth.prepareStatement("""
                SELECT eagle_restore_account_event(?, ?, encode(sha256(convert_to(?, 'UTF8')), 'hex'),
                       ?, timestamp '2026-12-16 01:00:00', 'recover test event')
                """)) {
            restore.setObject(1, operation);
            restore.setString(2, id);
            restore.setObject(4, event);
            for (int attempt = 0; attempt < 3; attempt++) {
                boolean match = attempt == 1;
                restore.setString(3, attempt == 0 ? "stale" : "private-outbox-marker");
                try (var result = restore.executeQuery()) {
                    assertThat(result.next()).isTrue();
                    assertThat(result.getBoolean(1)).isEqualTo(match);
                }
                if (match) {
                    await().atMost(Duration.ofSeconds(45)).untilAsserted(() ->
                            assertThat(status(auth, id)).isEqualTo("COMPLETED"));
                }
            }
        }
        try (var audit = auth.prepareStatement("""
                SELECT count(*) FROM eagle_account_event_replay WHERE operation_id=? AND record_id=? AND event_id=?
                AND previous_payload_sha256=encode(sha256(convert_to('private-outbox-marker','UTF8')), 'hex')
                AND operator_name=session_user
                """)) {
            audit.setObject(1, operation);
            audit.setString(2, id);
            audit.setString(3, event.toString());
            try (var row = audit.executeQuery()) {
                assertThat(row.next()).isTrue();
                assertThat(row.getInt(1)).isOne();
            }
        }
        checkUsers(system, 1);
    }

    private static void verify(Connection auth, Connection system, boolean register, boolean local) throws Exception {
        String id = UUID.randomUUID().toString();
        String event = UUID.randomUUID().toString();
        String action = register ? "registered" : "deleted";
        var body = new HashMap<String, Object>();
        body.put("identity", Map.of("eventId", event, "occurredOn", "2026-12-16T01:00:00"));
        if (register) {
            body.put("accountId", ACCOUNT);
        }
        try (var insert = auth.prepareStatement("""
                INSERT INTO outbox_record (id, status, record_key, record_type, payload, created_at,
                    next_retry_at, failure_count, partition_no, handler_id)
                VALUES (?, 'NEW', 'account-920005', ?, ?, now(), now(), ?, (SELECT min(partition_number)
                    FROM outbox_partition), ?)
                """)) {
            insert.setString(1, id);
            insert.setString(2, "com.eagle.auth.core.domain.event.Account" + (register ? "Registered" : "Deleted") + "Event");
            insert.setString(3, JSON.writeValueAsString(body));
            insert.setInt(4, local ? 8 : 0);
            insert.setString(5, "auth.account." + action);
            assertThat(insert.executeUpdate()).isOne();
        }
        String before = local ? "FAILED" : "COMPLETED";
        await().atMost(Duration.ofSeconds(60)).untilAsserted(() -> {
            assertThat(status(auth, id)).isEqualTo(before);
            if (!local) {
                try (var dead = system.prepareStatement("SELECT status FROM sys_dead_letter WHERE event_id=?")) {
                    dead.setString(1, event);
                    try (var row = dead.executeQuery()) {
                        assertThat(row.next()).isTrue();
                        assertThat(row.getString(1)).isEqualTo("PENDING");
                    }
                }
            }
        });
        checkUsers(system, register ? 0 : 1);
        if (!local) {
            archive(auth, id, event, 0);
        }
        UUID operation = UUID.randomUUID();
        assertThat(replay(auth, operation, id, "wrong-event")).isFalse();
        assertThat(replay(auth, operation, id, event)).isTrue();
        await().atMost(Duration.ofSeconds(45)).untilAsserted(() -> {
            assertThat(status(auth, id)).isEqualTo("COMPLETED");
            checkUsers(system, register ? 1 : 0);
        });
        assertThat(replay(auth, operation, id, event)).isFalse();
        if (!local) {
            archive(auth, id, event, 1);
            assertThat(replay(auth, operation, id, event)).isFalse();
        }
        try (var audit = auth.prepareStatement("""
                SELECT previous_status, operator_name = session_user, length(previous_payload_sha256)
                FROM eagle_account_event_replay WHERE record_id = ? AND event_id = ?
                """)) {
            audit.setString(1, id);
            audit.setString(2, event);
            try (var row = audit.executeQuery()) {
                assertThat(row.next()).isTrue();
                assertThat(row.getString(1)).isEqualTo(before);
                assertThat(row.getBoolean(2)).isTrue();
                assertThat(row.getInt(3)).isEqualTo(64);
                assertThat(row.next()).isFalse();
            }
        }
    }

    private static void archive(Connection auth, String id, String event, int history) throws SQLException {
        auth.setAutoCommit(false);
        try (var sql = auth.createStatement();
             var age = auth.prepareStatement("UPDATE outbox_record SET completed_at=now()-interval '8 days' WHERE id=?");
             var lookup = auth.prepareStatement("""
                     SELECT archived, status, (SELECT count(*) FROM auth_replayed_snapshot WHERE source_id=?)
                     FROM auth_operations_event WHERE record_id=? AND event_id=?
                     """)) {
            age.setString(1, id);
            assertThat(age.executeUpdate()).isOne();
            assertThat(sql.executeUpdate("UPDATE auth_retention_policy SET paused=false WHERE kind='completed' AND paused")).isOne();
            try (var rows = sql.executeQuery("SELECT auth_retention_batch(gen_random_uuid(),'completed',10,'SMOKE-7')")) {
                assertThat(rows.next()).isTrue();
                assertThat(rows.getInt(1)).isOne();
            }
            sql.executeUpdate("UPDATE auth_retention_policy SET paused=true WHERE kind='completed'");
            lookup.setString(1, id);
            lookup.setString(2, id);
            lookup.setString(3, event);
            try (var rows = lookup.executeQuery()) {
                assertThat(rows.next()).isTrue();
                assertThat(rows.getBoolean(1)).isTrue();
                assertThat(rows.getString(2)).isEqualTo("COMPLETED");
                assertThat(rows.getInt(3)).isEqualTo(history);
                assertThat(rows.next()).isFalse();
            }
            auth.commit();
        } finally {
            auth.rollback();
            auth.setAutoCommit(true);
        }
    }

    private static void checkUsers(Connection system, int expected) throws SQLException {
        try (var stmt = system.createStatement();
             var row = stmt.executeQuery("SELECT count(*) FROM sys_user WHERE account_id=920005")) {
            assertThat(row.next()).isTrue();
            assertThat(row.getInt(1)).isEqualTo(expected);
        }
    }

    private static String status(Connection auth, String id) throws SQLException {
        try (var query = auth.prepareStatement("SELECT status FROM outbox_record WHERE id = ?")) {
            query.setString(1, id);
            try (var rows = query.executeQuery()) {
                assertThat(rows.next()).isTrue();
                return rows.getString(1);
            }
        }
    }

    static boolean replay(Connection auth, UUID operation, String id, String event) throws SQLException {
        try (var query = auth.prepareStatement("SELECT eagle_replay_account_event(?, ?, ?, 'smoke repair')")) {
            query.setObject(1, operation);
            query.setString(2, id);
            query.setString(3, event);
            try (var row = query.executeQuery()) {
                assertThat(row.next()).isTrue();
                return row.getBoolean(1);
            }
        }
    }
}
