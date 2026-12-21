package com.eagle.smoke;

import java.net.http.HttpRequest;
import java.sql.Statement;
import java.time.Duration;

import static com.eagle.smoke.LocalCapacityProbe.metric;
import static com.eagle.smoke.MultiTenancySmokeTest.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/** 本次临时 HA 集群只留一个恢复副本，排除另一调度器接手导致的假阳性。 */
final class SlowUploadProbe {
    static void verify(MonolithServices mono) throws Exception {
        var store = mono.objectStore();
        var docker = store.getDockerClient();
        try (var db = mono.systemDatabase(); var sql = db.createStatement()) {
            docker.pauseContainerCmd(store.getContainerId()).exec();
            try {
                sql.execute("""
                        INSERT INTO sys_file(id,tenant_id,deleted,create_time,size,version,bucket,object_key,
                                             original_name,uploaded_by,content_type)
                        SELECT n,CASE WHEN n=992033 THEN 't-beta' ELSE 't-alpha' END,true,now(),2,0,
                               'shared-files',CASE WHEN n=992033 THEN 't-beta/' ELSE 't-alpha/' END || n,
                               'test.txt','72','text/plain'
                        FROM generate_series(992001,992033) n;
                        INSERT INTO sys_pending_file_upload(tenant_id,file_id,payload,retry_at,create_time,version)
                        SELECT tenant_id,id,decode('4f4b','hex'),now()-interval '1 day' + (id-992000)*interval '1 second',
                               now(),0 FROM sys_file WHERE id BETWEEN 992001 AND 992033 ORDER BY id
                        """);
                await().atMost(Duration.ofSeconds(8)).until(() -> count(sql,
                        "select count(*) from sys_upload_recovery_log where file_id=992001 and state='CLAIMED'") == 1);
                long before = lastSample(mono);
                sql.execute("""
                        INSERT INTO announcement(tenant_id,category,target_type,title,content,publish_time,
                                                 expire_time,revoked,publication_pending,create_time,version)
                        SELECT 't-beta','SYSTEM','ALL','short-window','test',t,t+interval '3 seconds',false,true,now(),0
                        FROM (select (now() at time zone 'Asia/Shanghai')+interval '1 second' t) clock
                        """);
                await().atMost(Duration.ofSeconds(4)).until(() -> count(sql,
                        "select count(*) from announcement where title='short-window' and not publication_pending") == 1);
                long skew = count(sql, """
                        select (extract(epoch from ((clock_timestamp() at time zone 'Asia/Shanghai')-publish_time))*1000)::bigint
                        from announcement where title='short-window'
                        """);
                assertThat(skew).isBetween(0L, 2999L);
                await().atMost(Duration.ofSeconds(4)).until(() -> lastSample(mono) > before);
                assertThat(count(sql, "select count(*) from sys_file where id between 992001 and 992033 and deleted"))
                        .isEqualTo(33);
                System.out.printf("T11 publicationUpperBoundMs=%d sampleDeltaSeconds=%d%n", skew, lastSample(mono)-before);
            } finally {
                docker.unpauseContainerCmd(store.getContainerId()).exec();
            }
            await().atMost(Duration.ofSeconds(60)).until(() -> count(sql,
                    "select count(*) from sys_file where id between 992001 and 992033 and not deleted") == 33);
            assertThat(count(sql, """
                    select count(*) from sys_upload_recovery_log
                    where file_id between 992001 and 992033 and state='PUBLISHED'
                    """)).isEqualTo(33);
            assertThat(count(sql, """
                    select file_id from sys_upload_recovery_log where file_id between 992001 and 992033
                    and state='CLAIMED' order by seq offset 1 limit 1
                    """)).isEqualTo(992033);
            System.out.println("T11 busy=32 healthyClaimPosition=2 published=33");
        }
    }

    private static long count(Statement sql, String query) throws Exception {
        try (var row = sql.executeQuery(query)) {
            assertThat(row.next()).isTrue();
            return row.getLong(1);
        }
    }

    private static long lastSample(MonolithServices mono) throws Exception {
        var uri = mono.managementEndpoints().getFirst().resolve("/actuator/prometheus");
        return (long) metric(send(HTTP, HttpRequest.newBuilder(uri), 200).body(),
                "eagle_file_recovery_last_success_seconds");
    }
}
