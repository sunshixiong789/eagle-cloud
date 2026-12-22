package com.eagle.smoke;

import java.net.URI;
import java.nio.file.Files;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static com.eagle.smoke.MultiTenancySmokeTest.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/** 独立演练使用合成数据，所有启停动作都限定在本次创建的临时容器。 */
public final class RecoveryAcceptanceProbe {
    public static void main(String[] args) throws Exception {
        var folder = Files.createTempDirectory("eagle-recovery-");
        try (SERVICES; HTTP) {
            SERVICES.start(folder);
            awaitAdminAuthorization();
            URI gate = SERVICES.gateway();
            String token = loginPkce(gate, ProductionServices.ADMIN_USERNAME, SERVICES.adminPassword());
            for (String tenant : new String[]{"t-alpha", "t-beta"}) {
                send(HTTP, postJson(authorized(gate, "/system/api/tenants", token),
                        Map.of("tenantId", tenant, "name", tenant, "maxMembers", 100)), 201);
            }
            token = verifyRestore(token);
            if (System.getenv("EAGLE_PREVIOUS_MONOLITH") != null) {
                verifyPrevious(token);
            }
            if (SERVICES instanceof MonolithServices mono && mono.clustered()) {
                SnapshotRaceProbe.verify(mono.startPeer(), token);
                mono.stopWriter();
                SlowUploadProbe.verify(mono);
            }
            verifyExhausted(token);
            BlacklistBudgetProbe.verify(token);
        } finally {
            Files.deleteIfExists(folder.resolve("jwt.p12"));
            Files.deleteIfExists(folder);
        }
    }

    private static void verifyExhausted(String token) throws Exception {
        var gate = SERVICES.gateway();
        var key = java.util.UUID.randomUUID().toString();
        String path = "/system/api/files";
        long id = json(send(HTTP, attachment(gate, path, token, "t-alpha", key, 31), 201)).path("id").asLong();
        try (var db = SERVICES.systemDatabase(); var sql = db.createStatement()) {
            // 在一次性库中重建同一对象已经写入、提交发布失败并且租约耗尽的状态。
            db.setAutoCommit(false);
            assertThat(sql.executeUpdate("update sys_file set deleted=true where id=" + id)).isOne();
            try (var insert = db.prepareStatement("""
                    insert into sys_pending_file_upload(tenant_id,file_id,payload,retry_at,create_time,version,recovery_attempts)
                    values ('t-alpha',?,convert_to(repeat('x',31),'UTF8'),now()-interval '1 day',now(),0,8)
                    """)) {
                insert.setLong(1, id);
                insert.executeUpdate();
            }
            db.commit();
            db.setAutoCommit(true);
            var info = path + "/" + id + "/info";
            assertThat(json(send(HTTP, authorized(gate, info, token).header("X-Tenant-Id", "t-alpha"), 409))
                    .path("errorCode").asInt()).isEqualTo(40010);
            assertThat(json(send(HTTP, attachment(gate, path, token, "t-alpha", key, 31), 409))
                    .path("errorCode").asInt()).isEqualTo(40010);
            send(HTTP, authorized(gate, info, token).header("X-Tenant-Id", "t-beta"), 404);
            send(HTTP, authorized(gate, path + "/" + id, token).header("X-Tenant-Id", "t-alpha"), 404);
            try (var reset = db.prepareStatement("select sys_retry_upload(?,'t-alpha',?,'RECOVERY-TEST')")) {
                reset.setObject(1, java.util.UUID.randomUUID());
                reset.setLong(2, id);
                try (var row = reset.executeQuery()) {
                    assertThat(row.next() && row.getBoolean(1)).isTrue();
                }
            }
            await().atMost(Duration.ofSeconds(85)).untilAsserted(() ->
                    assertThat(send(HTTP, authorized(gate, path + "/" + id, token).header("X-Tenant-Id", "t-alpha"),
                            200).body()).isEqualTo("x".repeat(31)));
            assertThat(json(send(HTTP, attachment(gate, path, token, "t-alpha", key, 31), 201))
                    .path("id").asLong()).isEqualTo(id);
            try (var row = sql.executeQuery("select count(*) from sys_upload_recovery_log where state='PUBLISHED' and file_id=" + id)) {
                assertThat(row.next() && row.getInt(1) == 1).isTrue();
            }
            System.out.println("T04 exhausted=409 retry=409 foreign=404 resumed=200 published=1");
        }
    }

    static void stageUploads() throws Exception {
        try (var db = SERVICES.systemDatabase(); var sql = db.createStatement()) {
            sql.execute("""
                    INSERT INTO sys_tenant(tenant_id,name,status,create_time,max_members)
                        VALUES ('closed','fixture','DELETED',now(),5);
                    INSERT INTO sys_file(id,tenant_id,deleted,create_time,size,version,bucket,
                                         object_key,original_name,uploaded_by,content_type,content_hash)
                    SELECT id,tenant,true,now(),2,0,'eagle-dev-files',tenant||'/'||id,'fixture.txt','72','text/plain',
                           encode(sha256(decode('4f4b','hex')),'hex')
                    FROM (VALUES (901,'t-alpha'),(902,'closed'),(903,'t-alpha')) AS data(id,tenant);
                    INSERT INTO sys_pending_file_upload(tenant_id,file_id,payload,retry_at,create_time,version,recovery_attempts)
                    SELECT tenant_id,id,decode('4f4b','hex'),now()-interval '1 day',now(),0,
                        CASE WHEN id=901 THEN 0 ELSE 8 END FROM sys_file WHERE id IN (901,902,903);
                    UPDATE sys_pending_file_upload SET retained_at=now() WHERE file_id=902;
                    INSERT INTO sys_dead_letter(total_attempts,create_time,version,status,event_id,tag,consumer_group,topic,payload)
                    VALUES(4,now(),0,'PENDING','recovery-event','account.registered','system','accounts','fixture');
                    """);
        }
    }

    private static String verifyRestore(String token) throws Exception {
        boolean lite = SERVICES instanceof MonolithServices mono && !mono.clustered();
        URI gate = SERVICES.gateway();
        var id = verifyFileRoundTrip(gate, token);
        var identity = new RestoredIdentityProbe(gate, token);
        if (lite) {
            RestoredInboxProbe.prepare(gate, token);
        }
        long start = System.nanoTime();
        SERVICES.restoreDatabase();
        URI restored = SERVICES.gateway();
        if (SERVICES instanceof ProductionServices cluster) {
            ReliabilityProbe.awaitRegisteredRoutes(HTTP, cluster, 1, restored);
        }
        awaitAdminAuthorization();
        String admin = loginPkce(restored, ProductionServices.ADMIN_USERNAME, SERVICES.adminPassword());
        assertThat(send(HTTP, authorized(restored, "/system/api/files/" + id, admin), 200).body())
                .isEqualTo("tenant-content");
        verifyFileRoundTrip(restored, admin);
        if (lite) {
            await().atMost(Duration.ofSeconds(55)).untilAsserted(RecoveryAcceptanceProbe::checkInventory);
            assertThat(send(HTTP, authorized(restored, "/system/api/files/901", token)
                    .header("X-Tenant-Id", "t-alpha"), 200).body()).isEqualTo("OK");
            RestoredInboxProbe.verify(restored, token);
            checkInventory();
            System.out.printf("T07 restoredAppMs=%d published=1 retained=1 exhausted=1 priorRead=200 newWrite=201%n",
                    TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
        }
        identity.verify(restored);
        long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        assertThat(elapsed).isLessThan(300000);
        System.out.printf("V01_RESTORE mode=%s restoredAppMs=%d priorRead=200 newWrite=201%n",
                System.getProperty("eagle.smoke.task"), elapsed);
        return admin;
    }

    private static void checkInventory() throws Exception {
        try (var db = SERVICES.systemDatabase(); var sql = db.createStatement(); var row = sql.executeQuery("""
                SELECT (SELECT count(*) FROM sys_file WHERE id=901 AND tenant_id='t-alpha' AND NOT deleted)=1
                   AND (SELECT count(*) FROM sys_upload_recovery_log WHERE file_id=901 AND state='PUBLISHED')=1
                   AND (SELECT count(*) FROM sys_upload_recovery_log WHERE file_id=902 AND state='RETAINED')=1
                   AND (SELECT count(*) FROM sys_dead_letter WHERE event_id='recovery-event' AND status='PENDING'
                        AND payload='fixture')=1
                   AND (SELECT count(*) FROM sys_pending_file_upload p JOIN sys_file f
                        ON f.tenant_id=p.tenant_id AND f.id=p.file_id
                        WHERE f.deleted AND p.recovery_attempts=8 AND p.payload=decode('4f4b','hex')
                          AND ((p.file_id=902 AND p.retained_at IS NOT NULL)
                            OR (p.file_id=903 AND p.retained_at IS NULL)))=2
                """)) {
            assertThat(row.next() && row.getBoolean(1)).isTrue();
        }
    }

    private static void verifyPrevious(String admin) throws Exception {
        SERVICES.checkPreviousVersion(admin);
        if (SERVICES instanceof ProductionServices cluster) {
            ReliabilityProbe.awaitHealthyRoutes(HTTP, cluster, 1);
        }
        var path = "/system/roles/query?roleCode=prior_version";
        await().atMost(Duration.ofSeconds(50)).untilAsserted(() ->
                assertThat(json(send(HTTP, authorized(SERVICES.gateway(), path, admin)
                        .header("X-Tenant-Id", "t-alpha"), 200)).path("content").valueStream()
                        .map(r -> r.path("roleCode").asString())).containsExactly("prior_version"));
        if (SERVICES instanceof MonolithServices mono && !mono.clustered()) {
            checkInventory();
            PreviousSessionProbe.verifyRepair(mono, admin);
        }
        verifyFileRoundTrip(SERVICES.gateway(), admin);
        System.out.println("T06 archivedWrite=201 currentRead=200 currentWrite=201");
    }
}
