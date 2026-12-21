package com.eagle.smoke;

import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.eagle.smoke.BlacklistBudgetProbe.redis;
import static com.eagle.smoke.MultiTenancySmokeTest.*;
import static org.assertj.core.api.Assertions.assertThat;

/** 用 Redis COPY 保留实际序列化字节，在另一实例提交之后精确释放旧代次的回填。 */
final class SnapshotRaceProbe {
    private static final String SINGLE = "/dicts/type/NOTICE_TYPE";
    private static final String BATCH = "/dicts/types?dictTypes=NOTICE_TYPE,OPERATION_TYPE";
    private static final String LIST = "/announcements";
    private static final String ADMIN = "/admin/announcements";

    private record Fill(String key, String held) {
        static Fill capture(String pattern) throws Exception {
            String key = redis("--scan", "--pattern", pattern);
            assertThat(key).as(pattern).isNotBlank().doesNotContain("\n");
            var held = "fixture:" + UUID.randomUUID();
            assertThat(redis("COPY", key, held)).isEqualTo("1");
            return new Fill(key, held);
        }

        void release() throws Exception {
            assertThat(redis("COPY", held, key, "REPLACE")).isEqualTo("1");
            redis("DEL", held);
        }
    }

    static void verify(URI writer, String admin) throws Exception {
        var reader = SERVICES.gateway();
        for (var tenant : List.of("t-alpha", "t-beta")) {
            send(HTTP, authorized(reader, BATCH, admin).header("X-Tenant-Id", tenant), 200);
        }
        var partial = Fill.capture("*DICT_TYPES::v5:2:*");
        var created = send(HTTP, postJson(authorized(writer, "/dicts", admin),
                Map.of("dictType", "NOTICE_TYPE", "dictName", "before")), 201);
        String path = "/dicts/" + json(created).path("id").asLong();
        partial.release();
        for (String name : List.of("before", "after")) {
            for (String route : List.of(SINGLE, BATCH)) {
                assertThat(send(HTTP, authorized(reader, route, admin).header("X-Tenant-Id", "t-beta"), 200)
                        .body()).contains(name);
            }
            long revision;
            try (var db = SERVICES.systemDatabase(); var sql = db.createStatement();
                 var rows = sql.executeQuery("select revision from sys_snapshot_revision where scope='dictionary'")) {
                assertThat(rows.next()).isTrue();
                revision = rows.getLong(1);
            }
            var single = Fill.capture("*DICT_TYPE::v5:NOTICE_TYPE:" + revision);
            var batch = Fill.capture("*DICT_TYPES::v5:2:*:" + revision);
            if (name.equals("before")) {
                send(HTTP, putJson(authorized(writer, path, admin), Map.of("dictName", "after")), 200);
            } else {
                send(HTTP, authorized(writer, path, admin).DELETE(), 204);
            }
            single.release();
            batch.release();
        }
        send(HTTP, authorized(reader, SINGLE, admin).header("X-Tenant-Id", "t-alpha"), 404);
        assertThat(json(send(HTTP, authorized(reader, BATCH, admin), 200)).size()).isZero();

        assertThat(list(reader, admin, LIST)).isEqualTo("[]");
        var empty = Fill.capture("*t:t-alpha:announcement:active:v2:" + activeRevision());
        var publication = send(HTTP, postJson(authorized(writer, ADMIN, admin).header("X-Tenant-Id", "t-alpha"),
                Map.of("title", "snapshot-race", "category", "SYSTEM", "targetType", "ALL", "content", "probe")), 200);
        empty.release();
        assertThat(list(reader, admin, LIST)).contains("snapshot-race");
        assertThat(unread(reader, admin)).isOne();
        long version = activeRevision();
        var previous = Fill.capture("*t:t-alpha:announcement:active:v2:" + version);
        try (var db = SERVICES.systemDatabase(); var sql = db.createStatement()) {
            db.setAutoCommit(false);
            sql.executeUpdate("update announcement set revoked=true where title='snapshot-race'");
            db.rollback();
        }
        assertThat(activeRevision()).isEqualTo(version);
        assertThat(unread(reader, admin)).isOne();
        assertThat(redis("ACL", "SETUSER", "default", "-del")).isEqualTo("OK");
        try {
            send(HTTP, authorized(writer, ADMIN + "/" + json(publication).path("id").asLong(), admin)
                    .header("X-Tenant-Id", "t-alpha").DELETE(), 200);
        } finally {
            redis("ACL", "SETUSER", "default", "+del");
        }
        previous.release();
        assertThat(list(reader, admin, LIST)).isEqualTo("[]");
        assertThat(unread(reader, admin)).isZero();
        verifyCommitOrder(reader, writer, admin);
        System.out.println("T10 replicas=2 staleRefills=7 rollback=1 denyDelete=1 staleHits=0");
    }

    private static void verifyCommitOrder(URI reader, URI writer, String admin) throws Exception {
        // 先分配低 ID 的事务最后提交，验证 ID 大小和展示时间都不能冒充可见顺序。
        try (var db = SERVICES.systemDatabase(); var sql = db.createStatement()) {
            db.setAutoCommit(false);
            long id;
            try (var row = sql.executeQuery("select nextval(pg_get_serial_sequence('announcement','id'))")) {
                assertThat(row.next()).isTrue();
                id = row.getLong(1);
            }
            var first = send(HTTP, postJson(authorized(writer, ADMIN, admin).header("X-Tenant-Id", "t-alpha"),
                    Map.of("title", "first", "category", "SYSTEM", "targetType", "ALL", "content", "first")), 200);
            assertThat(json(first).path("id").asLong()).isGreaterThan(id);
            send(HTTP, authorized(reader, LIST + "/read-all", admin).header("X-Tenant-Id", "t-alpha")
                    .POST(java.net.http.HttpRequest.BodyPublishers.noBody()), 200);
            assertThat(unread(reader, admin)).isZero();
            try (var delayed = db.prepareStatement("""
                    insert into announcement(id,tenant_id,category,target_type,title,content,publish_time,
                                             revoked,publication_pending,create_time,version)
                    values (?,'t-alpha','SYSTEM','ALL','commit-last','delayed',now()-interval '1 day',
                            false,false,now(),0)
                    """)) {
                delayed.setLong(1, id);
                delayed.executeUpdate();
            }
            db.commit();
            assertThat(unread(reader, admin)).isOne();
            assertThat(unread(writer, admin)).isOne();
        }
    }

    private static String list(URI node, String admin, String path) throws Exception {
        return send(HTTP, authorized(node, path, admin).header("X-Tenant-Id", "t-alpha"), 200).body();
    }

    private static long unread(URI node, String admin) throws Exception {
        return json(send(HTTP, authorized(node, LIST + "/unread-count", admin)
                .header("X-Tenant-Id", "t-alpha"), 200)).path("count").asLong();
    }
}
