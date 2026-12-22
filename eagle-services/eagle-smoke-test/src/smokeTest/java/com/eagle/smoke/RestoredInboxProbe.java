package com.eagle.smoke;

import java.net.URI;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static com.eagle.smoke.MultiTenancySmokeTest.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/** 在独占 Lite 库验证跨事务回执顺序、恢复后身份和重放结果。 */
final class RestoredInboxProbe {
    private static final String LIST = "/system/announcements";
    private static final String MESSAGES = "/system/messages";
    private static final String EVENT = "174e744f-52d7-4422-ad13-88b0a5741ce9";

    private RestoredInboxProbe() {
    }

    static void prepare(URI gate, String token) throws Exception {
        long user = jwtPayload(token).path("id").asLong();
        assertThat(user).isPositive();
        assertThat(jwtPayload(token).path("tenant_id").asString()).isEqualTo("0");
        try (var db = SERVICES.systemDatabase(); var sql = db.createStatement()) {
            sql.executeUpdate("""
                    insert into user_message(is_read,create_time,user_id,version,category,biz_key,title,content,tenant_id)
                    select done,now(),%d,0,'SYSTEM',code,code,code,'0'
                    from (values (false,'restore-new'),(true,'restore-read')) as v(done,code)
                    """.formatted(user));
            publish(sql, "first");
        }
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var a = pool.submit(() -> acknowledge(gate, token));
            var b = pool.submit(() -> acknowledge(gate, token));
            assertThat(a.get(20, TimeUnit.SECONDS)).isEqualTo(200);
            assertThat(b.get(20, TimeUnit.SECONDS)).isEqualTo(200);
            // 事务乙占住同一用户的锁。等甲已读完旧快照并等待游标时，乙发布并在独立连接上提交新回执。
            try (var db = SERVICES.systemDatabase(); var sql = db.createStatement()) {
                db.setAutoCommit(false);
                sql.execute("select pg_advisory_xact_lock(hashtextextended('announcement-receipt:0:" + user + "',0))");
                var older = pool.submit(() -> acknowledge(gate, token));
                await().atMost(Duration.ofSeconds(6)).until(() -> {
                    try (var row = sql.executeQuery("""
                            select exists(select 1 from pg_locks
                               where not granted and locktype='advisory' and pg_backend_pid()=any(pg_blocking_pids(pid)))
                            """)) {
                        return row.next() && row.getBoolean(1);
                    }
                });
                publish(sql, "second");
                assertThat(sql.executeUpdate("""
                        update user_announcement_cursor set version=version+1,
                          read_ids=(select string_agg(id::text,',' order by id) from announcement where tenant_id='0')
                        where tenant_id='0' and user_id=%d
                        """.formatted(user))).isOne();
                db.commit();
                assertThat(older.get(15, TimeUnit.SECONDS)).isEqualTo(200);
            }
        }
        checkRead(gate, token, 0);
        try (var db = SERVICES.systemDatabase(); var sql = db.createStatement()) {
            publish(sql, "late");
            sql.executeUpdate("""
                    insert into auth_account(id,create_time,version,status,username,password)
                    values(920006,now(),0,'ACTIVE','restore-replay','fixture');
                    insert into outbox_record(id,status,record_key,record_type,payload,created_at,
                                              next_retry_at,failure_count,partition_no,handler_id)
                    values ('restore-account','FAILED','account-920006','com.eagle.auth.core.domain.event.AccountRegisteredEvent',
                      '{"identity":{"eventId":"%s","occurredOn":"2026-12-16T01:00:00"},"accountId":920006}',
                      now(),now(),8,(select min(partition_number) from outbox_partition),'auth.account.registered')
                    """.formatted(EVENT));
        }
        checkRead(gate, token, 1);
        System.out.println("U06 concurrentFirst=2 oldSnapshotLast=true confirmed=2 lateUnread=1");
    }

    private static int acknowledge(URI gate, String token) throws Exception {
        return send(HTTP, authorized(gate, LIST + "/read-all", token)
                .POST(HttpRequest.BodyPublishers.noBody()), 200).statusCode();
    }

    private static void publish(java.sql.Statement sql, String name) throws Exception {
        try (var insert = sql.getConnection().prepareStatement("""
                insert into announcement(tenant_id,category,target_type,title,content,publish_time,
                                         revoked,publication_pending,create_time,version)
                values('0','SYSTEM','ALL',?,'fixture',timestamp '2026-01-01',false,false,now(),0)
                """)) {
            insert.setString(1, name);
            assertThat(insert.executeUpdate()).isOne();
        }
    }

    private static void checkRead(URI gate, String token, int unread) throws Exception {
        var visible = json(send(HTTP, authorized(gate, LIST, token), 200));
        assertThat(visible.valueStream().filter(n -> n.path("isRead").asBoolean())
                .map(n -> n.path("title").asString())).containsExactlyInAnyOrder("first", "second");
        assertThat(json(send(HTTP, authorized(gate, LIST + "/unread-count", token), 200))
                .path("count").asLong()).isEqualTo(unread);
        assertThat(json(send(HTTP, authorized(gate, MESSAGES + "/unread-count", token), 200))
                .path("count").asLong()).isOne();
        var rows = json(send(HTTP, authorized(gate, MESSAGES, token), 200)).path("content");
        assertThat(rows.valueStream().map(n -> n.path("content").asString()))
                .containsExactlyInAnyOrder("restore-new", "restore-read");
        assertThat(rows.valueStream().filter(n -> !n.path("isRead").asBoolean())
                .map(n -> n.path("content").asString())).containsExactly("restore-new");
    }

    static void verify(URI gate, String token) throws Exception {
        checkRead(gate, token, 1);
        try (var db = SERVICES.systemDatabase(); var sql = db.createStatement()) {
            var operation = UUID.randomUUID();
            assertThat(AccountReplayProbe.replay(db, operation, "restore-account", EVENT)).isTrue();
            await().atMost(Duration.ofSeconds(45)).until(() -> {
                try (var row = sql.executeQuery("""
                        select (select count(*) from sys_user where account_id=920006)=1
                           and (select count(*) from eagle_account_event_replay where record_id='restore-account')=1
                           and (select status from outbox_record where id='restore-account')='COMPLETED'
                        """)) {
                    return row.next() && row.getBoolean(1);
                }
            });
            assertThat(AccountReplayProbe.replay(db, operation, "restore-account", EVENT)).isFalse();
        }
        System.out.println("U04 restoredMessages=2 unread=1 announcementsUnread=1 replay=true,false profiles=1 audit=1");
    }
}
