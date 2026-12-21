package com.eagle.smoke;

import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Statement;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static com.eagle.smoke.MultiTenancySmokeTest.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/** 在一次性测试库中让停用请求排在暂存之后、发布之前。 */
final class UploadFreezeProbe {
    private static final String TENANTS = "/system/api/tenants";
    private static final String FILES = "/system/api/files";
    private static final String TENANT = "upload-freeze";

    static void verify(URI gateway, String admin) throws Exception {
        send(HTTP, postJson(authorized(gateway, TENANTS, admin), Map.of("tenantId", TENANT, "name", TENANT)), 201);
        try (var db = SERVICES.systemDatabase(); var sql = db.createStatement()) {
            sql.execute("""
                    create function test_pause_reservation() returns trigger language plpgsql as $$
                    begin
                      if new.tenant_id='upload-freeze' then perform pg_advisory_xact_lock(2034); end if;
                      return new;
                    end $$;
                    create trigger test_pause_reservation after insert on sys_pending_file_upload
                      for each row execute function test_pause_reservation();
                    """);
            try {
                verifyReceipt(gateway, admin, sql);
            } finally {
                sql.execute("drop trigger test_pause_reservation on sys_pending_file_upload; "
                        + "drop function test_pause_reservation()");
            }
        }
    }

    private static void verifyReceipt(URI gateway, String admin, Statement sql) throws Exception {
        String body = "--upload\r\nContent-Disposition: form-data; name=\"file\"; filename=\"sample.txt\"\r\n"
                + "Content-Type: text/plain\r\n\r\nsample\r\n--upload--\r\n";
        var upload = authorized(gateway, FILES, admin).header("X-Tenant-Id", TENANT)
                .header("Content-Type", "multipart/form-data; boundary=upload")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
        sql.execute("select pg_advisory_lock(2034)");
        var submitted = HTTP.sendAsync(upload, HttpResponse.BodyHandlers.ofString());
        var suspend = authorized(gateway, TENANTS + "/" + TENANT + "/suspend", admin)
                .POST(HttpRequest.BodyPublishers.noBody()).build();
        java.util.concurrent.CompletableFuture<HttpResponse<Void>> suspended;
        try {
            await().atMost(Duration.ofSeconds(8)).until(() -> count(sql, """
                    select count(*) from pg_stat_activity where pg_backend_pid()=any(pg_blocking_pids(pid))
                      and wait_event='advisory'
                    """) == 1);
            suspended = HTTP.sendAsync(suspend, HttpResponse.BodyHandlers.discarding());
            await().atMost(Duration.ofSeconds(8)).until(() -> count(sql, """
                    select count(*) from pg_stat_activity where query like '%sys_tenant%'
                      and wait_event_type='Lock' and exists (select 1 from pg_stat_activity holder
                      where holder.wait_event='advisory' and holder.pid=any(pg_blocking_pids(pg_stat_activity.pid)))
                    """) == 1);
        } finally {
            sql.execute("select pg_advisory_unlock(2034)");
        }
        var receipt = submitted.get(30, TimeUnit.SECONDS);
        assertThat(suspended.get(30, TimeUnit.SECONDS).statusCode()).isEqualTo(204);
        assertThat(receipt.statusCode()).isEqualTo(202);
        long id = json(receipt).path("id").asLong();
        assertThat(id).isPositive();
        assertThat(receipt.headers().firstValue("Location")).contains("files/" + id + "/info");
        assertThat(receipt.headers().firstValue("Retry-After")).contains("300");
        assertThat(HTTP.send(upload, HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(403);
        assertThat(count(sql, "select count(*) from sys_file where tenant_id='upload-freeze'")).isOne();
        assertThat(count(sql, "select count(*) from sys_file where tenant_id='upload-freeze' and not deleted")).isZero();
        assertThat(count(sql, "select count(*) from sys_pending_file_upload where tenant_id='upload-freeze'")).isOne();
        send(HTTP, authorized(gateway, TENANTS + "/" + TENANT + "/activate", admin)
                .POST(HttpRequest.BodyPublishers.noBody()), 204);
        assertThat(sql.executeUpdate("update sys_pending_file_upload set retry_at=now() "
                + "where tenant_id='upload-freeze' and file_id=" + id)).isOne();
        await().atMost(Duration.ofSeconds(90)).until(() ->
                count(sql, "select count(*) from sys_pending_file_upload where tenant_id='upload-freeze'") == 0);
        assertThat(send(HTTP, authorized(gateway, FILES + "/" + id, admin)
                .header("X-Tenant-Id", TENANT), 200).body()).isEqualTo("sample");
        assertThat(count(sql, "select count(*) from sys_file where tenant_id='upload-freeze'")).isOne();
        for (String state : java.util.List.of("CLAIMED", "PUBLISHED")) {
            assertThat(count(sql, "select count(*) from sys_upload_recovery_log where tenant_id='upload-freeze' "
                    + "and file_id=" + id + " and state='" + state + "'")).isOne();
        }
        String change = TENANTS + "/" + TENANT + "/lifecycle/";
        send(HTTP, postJson(authorized(gateway, change + "REQUEST_CLOSURE", admin), Map.of()), 200);
        assertThat(sql.executeUpdate("update sys_tenant set closure_due_at=now()-interval '1 day' "
                + "where tenant_id='upload-freeze' and closure_due_at is not null")).isOne();
        send(HTTP, postJson(authorized(gateway, change + "COMPLETE_CLOSURE", admin), Map.of()), 200);
        assertThat(HTTP.send(upload, HttpResponse.BodyHandlers.discarding()).statusCode()).isEqualTo(403);
        assertThat(count(sql, "select count(*) from sys_file where tenant_id='upload-freeze'")).isOne();
        assertThat(count(sql, "select count(*) from sys_pending_file_upload where tenant_id='upload-freeze'")).isZero();
        System.out.println("upload freeze accepted=202 refused=403 pending=0 files=1 originalContent=true "
                + "claims=1 published=1 closed=403");
    }

    private static int count(Statement sql, String query) throws Exception {
        try (var result = sql.executeQuery(query)) {
            result.next();
            return result.getInt(1);
        }
    }
}
