"""只在无网络的临时容器中演练升级、运维权限、备份和异机容器恢复。"""
from contextlib import contextmanager, ExitStack
import hashlib
import json
import os
from pathlib import Path
import subprocess
import time
import uuid

ROOT = Path(__file__).resolve().parents[2]
PG = "postgres:16-alpine"
REDIS = "redis:8.6.1-alpine"
MINIO = os.getenv("EAGLE_SMOKE_MINIO_IMAGE", "coollabsio/minio:RELEASE.2025-04-22T22-12-26Z")
PAYLOADS = {"blue": b"saved-content", "red": b"other-content"}


def check(value, message):
    if not value:
        raise RuntimeError(message)


def docker(*args, data=None, reject=False):
    result = subprocess.run(["docker", *args], input=data, capture_output=True, timeout=120)
    if reject:
        check(result.returncode and b"permission denied" in result.stderr, "未拒绝越权操作")
    elif result.returncode:
        raise RuntimeError(result.stderr.decode()[-1200:])
    return result.stdout


@contextmanager
def server(image):
    params = ["-e", "POSTGRES_HOST_AUTH_METHOD=trust", PG] if image == PG else [
        image, "redis-server", "--appendonly", "no", "--save", ""]
    cid = docker("run", "--rm", "--network", "none", "-d", *params).decode().strip()
    try:
        wait(cid, image)
        yield cid
    finally:
        docker("stop", "-t", "3", cid)


def wait(cid, image):
    for _ in range(120):
        try:
            if image == PG:
                # 不要连接 entrypoint 初始化阶段的临时 Unix socket。
                if b"accepting connections" in docker("exec", cid, "pg_isready", "-h", "127.0.0.1", "-U", "postgres"):
                    return
            elif b"PONG" in docker("exec", cid, "redis-cli", "PING"):
                return
        except RuntimeError:
            pass
        time.sleep(.5)
    raise TimeoutError("测试依赖未就绪")


@contextmanager
def object_store():
    cid = docker("run", "--rm", "--network", "none", "-d", "-e", "MINIO_ROOT_USER=fixture",
                 "-e", "MINIO_ROOT_PASSWORD=" + uuid.uuid4().hex, "--entrypoint", "/usr/bin/minio",
                 MINIO, "server", "/data").decode().strip()
    try:
        for _ in range(30):
            try:
                docker("exec", cid, "sh", "-ec",
                       'mc alias set fixture http://127.0.0.1:9000 fixture "$MINIO_ROOT_PASSWORD"')
                docker("exec", cid, "mc", "mb", "--ignore-existing", "fixture/smoke")
                break
            except RuntimeError:
                time.sleep(.5)
        else:
            raise TimeoutError("隔离对象存储未就绪")
        yield cid
    finally:
        docker("stop", "-t", "3", cid)


def sql(cid, db, statement, *bindings, deny=False):
    args = [item for binding in bindings for item in ("-v", binding)]
    return docker("exec", "-i", cid, "psql", "-XqAt", "-U", "postgres", "-d", db, "-v",
                  "ON_ERROR_STOP=1", *args, data=statement.encode(), reject=deny).decode().strip()


def operation(name):
    return (ROOT / "deploy/operations" / (name + ".sql")).read_text()


def migrate(cid, db, service):
    folder = ROOT / ("eagle-services/eagle-" + service + "-service/src/main/resources/db/migration") / service
    files = sorted(folder.glob("V*.sql"), key=lambda f: int(f.name[1:].split("__")[0]))
    for f in files:
        if db == "legacy" and f.name.startswith("V202612180001"):
            sql(cid, db, """INSERT INTO sys_tenant(tenant_id,name,status,create_time)
                VALUES ('old','fixture','DELETED',now())""")
        if db == "legacy" and f.name.startswith("V202612210003"):
            sql(cid, db, """
                INSERT INTO user_announcement_cursor(tenant_id,user_id,last_read_publish_time,create_time,version)
                    VALUES ('blue',72,timestamp '2026-01-01 01:01:01',now(),0);
                INSERT INTO announcement(id,tenant_id,category,target_type,title,content,publish_time,
                                         revoked,publication_pending,create_time,version)
                SELECT id,tenant,'SYSTEM',audience,'fixture','x',timestamp '2026-01-01 01:01:01',
                       false,pending,now(),0
                FROM (VALUES (1,'blue','ALL',false),(2,'red','ALL',false),(3,'blue','ALL',true),
                             (4,'blue','ROLE',false)) AS a(id,tenant,audience,pending);
            """)
        if f.name.startswith("V202612160001"):
            sql(cid, db, """INSERT INTO oauth2_authorization
            (id, registered_client_id, principal_name, authorization_grant_type, refresh_token_value, access_token_metadata)
            VALUES ('pre','old','synthetic','authorization_code','sample','{"claims":{"jti":"old-session"}}');""")
            # 故障发生在回填执行后、事务提交前。重开连接确认 DDL 及回填均已撤销。
            sql(cid, db, "BEGIN;\n" + f.read_text() + "\nROLLBACK;")
            check(sql(cid, db, """SELECT count(*) FROM information_schema.columns WHERE
              table_name='oauth2_authorization' AND column_name='eagle_access_jti'""") == "0", "回填中断未回滚")
        sql(cid, db, "BEGIN;\n" + f.read_text() + "\nCOMMIT;")
    if service == "auth":
        check(sql(cid, db, "SELECT eagle_access_jti FROM oauth2_authorization WHERE id='pre'") == "old-session",
              "历史授权未回填")


def exercise(cid):
    sql(cid, "postgres", "CREATE ROLE observer; CREATE ROLE reader; CREATE DATABASE auth; CREATE DATABASE system;")
    sql(cid, "postgres", "CREATE DATABASE legacy;")
    migrate(cid, "legacy", "system")
    check(sql(cid, "legacy", """SELECT count(*) FROM sys_tenant WHERE tenant_id='old'
        AND status='DELETED' AND closure_due_at IS NULL""") == "1", "历史终态丢失")
    check(sql(cid, "legacy", "SELECT read_ids FROM user_announcement_cursor WHERE user_id=72") == "1",
          "旧读位迁移越过租户、受众或预约边界")
    for db in ("auth", "system"):
        migrate(cid, db, db)
    sql(cid, "auth", """
        INSERT INTO auth_account(id,create_time,version,status,username,password)
            VALUES (72,now(),0,'ACTIVE','synthetic','never-record-secret');
        INSERT INTO outbox_record(id,status,record_key,record_type,payload,created_at,next_retry_at,failure_count,
            partition_no,handler_id,failure_reason)
        VALUES ('r','FAILED','account-72','com.eagle.auth.core.domain.event.AccountRegisteredEvent',
          '{"identity":{"eventId":"event-72"},"accountId":72}',now(),now(),8,0,'auth.account.registered','sensitive');
        GRANT SELECT ON auth_operations_event TO reader;""")
    sql(cid, "system", """
        INSERT INTO sys_tenant(tenant_id,name,status,create_time,max_members) VALUES ('blue','fixture','ACTIVE',now(),5);
        INSERT INTO sys_tenant_member(tenant_id,account_id,status,owner,joined_at,create_time)
            VALUES ('blue',72,'ACTIVE',true,now(),now());
        INSERT INTO sys_dead_letter(total_attempts,create_time,version,status,event_id,tag,consumer_group,topic,payload)
            VALUES(4,now(),0,'PENDING','event-72','account.registered','system','accounts','never-record-secret');
        INSERT INTO user_message_failure(event_id,tenant_id,total_attempts) VALUES ('event-73','blue',4);
        GRANT SELECT ON sys_operations_event TO reader;
        INSERT INTO sys_file(id,tenant_id,deleted,create_time,size,version,bucket,object_key,original_name,uploaded_by)
            VALUES(900,'blue',false,now(),13,0,'smoke','blue/fixture','example.txt','72');""")
    for db, name, table, status in [("auth", "source", "outbox_record", "FAILED"),
                                    ("system", "consumer", "sys_dead_letter", "PENDING")]:
        sql(cid, db, "SET ROLE observer;\n" + operation(name), "event_id=event-72", deny=True)
        sql(cid, db, "SET ROLE reader; SELECT payload FROM " + table, deny=True)
        output = sql(cid, db, "SET ROLE reader;\n" + operation(name), "event_id=event-72")
        check(status in output and "sensitive" not in output and "secret" not in output, "运维视图未隔离")
    check("user_message_send|FAILED|4" in sql(cid, "system", "SET ROLE reader;\n" + operation("consumer"),
                                            "event_id=event-73"), "站内信终态不可查询")
    sql(cid, "system", """
        INSERT INTO sys_pending_file_upload(tenant_id,file_id,payload,retry_at,create_time,version,recovery_attempts)
        VALUES ('blue',901,decode('01','hex'),now()-interval '1 minute',now(),0,8);
        INSERT INTO sys_file(id,tenant_id,deleted,create_time,size,version,bucket,object_key,original_name,
                             uploaded_by,content_type,content_hash)
            SELECT id,tenant,true,now(),1,0,'smoke',tenant||'/'||id,'staged.txt','72','text/plain',
                   encode(sha256(decode(payload,'hex')),'hex')
            FROM (VALUES (901,'blue','01'), (902,'closed','02'), (903,'blue','03')) AS data(id,tenant,payload);
        GRANT SELECT ON sys_upload_operations TO reader;""")
    check(sql(cid, "system", "SET ROLE reader; SELECT exhausted FROM sys_upload_operations") == "t",
          "预算耗尽未显示")
    upload = ("file_id=901", "ticket=OPS-901", "operation_id=" + str(uuid.uuid4()))
    sql(cid, "system", "SET ROLE reader;\n" + operation("upload"), *upload, "tenant_id=blue", deny=True)
    for tenant, expected in (("red","f"), ("blue","t"), ("blue","f")):
        check(sql(cid, "system", operation("upload"), *upload, "tenant_id=" + tenant) == expected, "补偿范围异常")
    check(sql(cid, "system", "SELECT count(*) FROM sys_upload_replay") == "1", "补偿审计不唯一")
    sql(cid, "system", """
        INSERT INTO sys_pending_file_upload(tenant_id,file_id,payload,retry_at,create_time,version,recovery_attempts)
        VALUES ('closed',902,decode('02','hex'),now()-interval '1 minute',now(),0,8),
               ('blue',903,decode('03','hex'),now()-interval '1 minute',now(),0,8);
        UPDATE sys_pending_file_upload SET retained_at=now() WHERE file_id=902;
        UPDATE sys_pending_file_upload SET retained_at=retained_at WHERE file_id=902;""")
    check(sql(cid, "system", operation("upload"), "file_id=902", "ticket=OPS-902", "tenant_id=closed",
              "operation_id="+str(uuid.uuid4())) == "f", "已保留任务不应复位")
    check(sql(cid, "system", "SELECT count(*) FROM sys_upload_recovery_log WHERE file_id=902 AND state='RETAINED'") == "1"
          and sql(cid, "system", "SET ROLE reader; SELECT exhausted,retained_at IS NOT NULL FROM sys_upload_operations "
                  "WHERE file_id=902") == "f|t", "保留状态或台账错误")
    bindings = ("event_id=event-72", "record_id=r", "ticket=OPS-72", "operation_id=" + str(uuid.uuid4()))
    sql(cid, "auth", "SET ROLE reader;\n" + operation("replay"), *bindings, deny=True)
    for expected in ("t", "f"):
        check(sql(cid, "auth", operation("replay"), *bindings) == expected, "重放未幂等")
    check(sql(cid, "auth", """SELECT count(*) FROM eagle_account_event_replay WHERE operator_name=session_user
         AND event_id='event-72' AND reason='OPS-72' AND previous_status='FAILED'""") == "1", "重放审计缺失")
    # 消费端仍有未结死信。归档不得让受限检索、旧工单去重或源端身份校验失效。
    check(sql(cid, "auth", """UPDATE outbox_record SET status='COMPLETED', completed_at=now()-interval '8 days'
            WHERE id='r';
        SELECT auth_retention_batch(gen_random_uuid(),'completed',10,'OPS-73');
        BEGIN;
        UPDATE auth_retention_policy SET paused=false WHERE kind='completed';
        SELECT auth_retention_batch(gen_random_uuid(),'completed',10,'OPS-73');
        UPDATE auth_retention_policy SET paused=true WHERE kind='completed';
        COMMIT;""") == "0\n1", "归档默认值或跨期搬移错误")
    check(sql(cid, "auth", "SET ROLE reader;\n" + operation("source"), "event_id=event-72").endswith("|t"),
          "源事件归档后不可查")
    sql(cid, "auth", "SET ROLE reader; SELECT snapshot FROM auth_retention_archive", deny=True)
    sql(cid, "auth", "SET ROLE reader; SELECT snapshot FROM auth_replayed_snapshot", deny=True)
    sql(cid, "auth", "SET ROLE reader;\n" + operation("replay"), *bindings, deny=True)
    for ticket, event, op, result in [
            ("OPS-72", "event-72", bindings[-1], "f"), (" ", "event-72", "operation_id="+str(uuid.uuid4()), "f"),
            ("OPS-73", "wrong", "operation_id="+str(uuid.uuid4()), "f"),
            ("OPS-73", "event-72", "operation_id="+str(uuid.uuid4()), "t")]:
        check(sql(cid, "auth", operation("replay"), "event_id="+event, "record_id=r", "ticket="+ticket, op)
              == result, "归档重放工单或身份校验失败")
    check(sql(cid, "auth", """SELECT count(*) FROM auth_replayed_snapshot s JOIN eagle_account_event_replay r
          USING(operation_id) WHERE r.reason='OPS-73' AND r.previous_status='COMPLETED'
          AND r.record_id=s.source_id AND r.event_id='event-72'
          AND r.previous_payload_sha256=encode(sha256(convert_to(s.snapshot->>'payload','UTF8')),'hex')""") == "1",
          "归档快照与重放审计不一致")
    for db, name, business, write, state in [
        ("auth","auth","auth_account","UPDATE auth_account SET status='FROZEN' WHERE id=72",
         "SELECT status FROM auth_account WHERE id=72"),
        ("system","sys","sys_tenant","UPDATE sys_tenant SET status='SUSPENDED' WHERE tenant_id='blue'",
         "SELECT status FROM sys_tenant WHERE tenant_id='blue'")]:
        table = name + "_change_audit"
        sql(cid, db, "SET ROLE reader; SELECT * FROM " + table, deny=True)
        sql(cid, db, f"SET ROLE reader; SELECT {name}_archive_changes()", deny=True)
        sql(cid, db, f"GRANT SELECT ON {table} TO observer;")
        output = sql(cid, db, f"SET ROLE observer; SELECT row_to_json(a) FROM {table} a")
        check(business in output and "secret" not in output and "synthetic" not in output, "审计字段超出范围")
        sql(cid, db, f"ALTER TABLE {table} ADD CONSTRAINT inject CHECK (operation <> 'UPDATE')")
        try:
            sql(cid, db, write)
        except RuntimeError as ex:
            check("inject" in str(ex), "审计注入未生效")
        else:
            raise AssertionError("无审计写入意外成功")
        check(sql(cid, db, state) == "ACTIVE", "审计失败时业务未回滚")
        sql(cid, db, f"ALTER TABLE {table} DROP CONSTRAINT inject; {write};")
        check(sql(cid, db, state) != "ACTIVE", "恢复后写入未生效")
        sql(cid, db, f"UPDATE {table} SET recorded_at=now()-interval '100 days' WHERE relation_name='{business}' AND operation='INSERT'")
        check(sql(cid, db, f"SELECT {name}_archive_changes()") == "0", "暂停时仍在移动")
        sql(cid, db, f"UPDATE {name}_retention_policy SET paused=false WHERE kind='changes'")
        check(sql(cid, db, f"SELECT {name}_archive_changes(); SELECT {name}_archive_changes();") == "1\n0",
              "归档不幂等")
    sql(cid, "auth", "DELETE FROM oauth2_authorization WHERE id='pre';")


def audit_history(cid):
    sql(cid, "system", "SET ROLE reader; SELECT * FROM sys_change_history", deny=True)
    sql(cid, "system", """
        GRANT SELECT ON sys_change_history,sys_change_archive TO observer;
        INSERT INTO sys_tenant(tenant_id,name,status,create_time,max_members)
            VALUES ('audit-target','never-record-secret','ACTIVE',now(),4);
        INSERT INTO sys_tenant_member(tenant_id,account_id,status,owner,joined_at,create_time)
            VALUES ('audit-target',77,'ACTIVE',true,now(),now());
        BEGIN;
        SET LOCAL eagle.actor='101'; SET LOCAL eagle.request='fixture-rollback';
        UPDATE sys_tenant SET max_members=5 WHERE tenant_id='audit-target';
        ROLLBACK;
        BEGIN;
        SET LOCAL eagle.actor='101'; SET LOCAL eagle.request='fixture-first';
        INSERT INTO sys_tenant_member_role(member_id,role_id)
            SELECT id,7001 FROM sys_tenant_member WHERE tenant_id='audit-target';
        UPDATE sys_tenant SET status='SUSPENDED', closure_due_at=now() WHERE tenant_id='audit-target';
        COMMIT;
        BEGIN;
        SET LOCAL eagle.actor='102'; SET LOCAL eagle.request='fixture-second';
        DELETE FROM sys_tenant_member_role WHERE role_id=7001;
        UPDATE sys_tenant SET status='ACTIVE',closure_due_at=NULL WHERE tenant_id='audit-target';
        UPDATE sys_tenant SET status='SUSPENDED', closure_due_at=now() WHERE tenant_id='audit-target';
        UPDATE sys_tenant SET status='DELETED', closure_due_at=NULL WHERE tenant_id='audit-target';
        COMMIT;
        UPDATE sys_change_audit SET recorded_at=now()-interval '100 days' WHERE request_id LIKE 'fixture-%';
        SELECT sys_archive_changes();
    """)
    rows = sql(cid, "system", """SET ROLE observer;
        SELECT actor_id, request_id, action, coalesce(after_state->>'role_id',before_state->>'role_id','-')
        FROM sys_change_history WHERE archived AND tenant_id='audit-target' ORDER BY seq""")
    check(rows.splitlines() == ["101|fixture-first|GRANT_ROLE|7001","101|fixture-first|REQUEST_CLOSURE|-",
          "102|fixture-second|REVOKE_ROLE|7001","102|fixture-second|CANCEL_CLOSURE|-",
          "102|fixture-second|REQUEST_CLOSURE|-","102|fixture-second|COMPLETE_CLOSURE|-"],
          "审计责任人、关联、回滚或归档不一致")
    check(sql(cid, "system", """SELECT count(*) FROM sys_change_history
          WHERE request_id='fixture-rollback' OR before_state::text LIKE '%secret%'
          OR after_state::text LIKE '%secret%'""") == "0", "审计发生泄漏或回滚残留")


def retention(cid):
    for db, owner in [("system", "sys"), ("auth", "auth")]:
        prefix = owner + "_retention"
        sql(cid, db, """INSERT INTO eagle_audit_log(id,success,occurred_at)
            SELECT g,true,now()-interval '200 days' FROM generate_series(31,34) AS g;
            INSERT INTO eagle_audit_log(id,success,occurred_at) VALUES(35,true,now());""")
        call = f"SELECT {prefix}_batch(:'request','audit',2,'OPS-18')"
        first = "request=" + str(uuid.uuid4())
        sql(cid, db, "SET ROLE reader;" + call, first, deny=True)
        sql(cid, db, f"""UPDATE {prefix}_policy SET paused=false;
            INSERT INTO {prefix}_hold VALUES ('audit','31','LEGAL');""")
        check(sql(cid, db, "BEGIN;" + call + ";ROLLBACK", first) == "2", "未命中批量上限")
        check(sql(cid, db, "SELECT count(*) FROM eagle_audit_log") == "5", "中断回滚失败")
        check(sql(cid, db, call, first) == "2" and sql(cid, db, call, first) == "0", "未去重")
        sql(cid, db, f"UPDATE {prefix}_policy SET paused=true WHERE kind='audit'")
        second = "request=" + str(uuid.uuid4())
        check(sql(cid, db, call, second) == "0", "未暂停")
        sql(cid, db, f"UPDATE {prefix}_policy SET paused=false WHERE kind='audit'")
        check(sql(cid, db, call, second) == "1", "续跑记录数异常")
        check(sql(cid, db, "SELECT id FROM eagle_audit_log ORDER BY id") == "31\n35", "误删保留项")
        sql(cid, db, f"DELETE FROM {prefix}_hold WHERE kind='audit' AND source_id='31'")
        check(sql(cid, db, call, "request=" + str(uuid.uuid4())) == "1", "释放保留后漏行")
        check(sql(cid, db, f"""SELECT sum(moved) FROM {prefix}_run
              WHERE ticket='OPS-18' AND executed_by=session_user""") == "4", "操作审计缺失")
        check(sql(cid, db, f"SELECT count(*) FROM {prefix}_archive WHERE kind='audit'") == "4", "归档不完整")
    # 单体共享审计归档策略，Auth 不能绕过 System 的暂停或保留例外。
    check(sql(cid, "auth", """BEGIN; CREATE TABLE sys_retention_policy(kind text);
        UPDATE eagle_audit_log SET occurred_at=now()-interval '300 days';
        SELECT auth_retention_batch(gen_random_uuid(),'audit',10,'OPS-18'); ROLLBACK;""") == "0",
          "共享审计策略被绕过")
    check(sql(cid, "system", """INSERT INTO sys_log(create_time,version,log_type,status,title)
        VALUES(now()-interval '60 days',0,'LOGIN','SUCCESS','login'),
              (now()-interval '60 days',0,'API_CALL','SUCCESS','api');
        SELECT sys_retention_batch(gen_random_uuid(),'runtime',10,'OPS-19');
        SELECT sys_retention_batch(gen_random_uuid(),'login',10,'OPS-19');
        SELECT log_type FROM sys_log""") == "1\n0\nLOGIN", "登录和运行日志保留期串用")
    check(sql(cid, "auth", """INSERT INTO outbox_record(id,status,record_key,record_type,payload,
          created_at,completed_at,next_retry_at,failure_count,partition_no,handler_id)
        SELECT v,v,'k','evt','{}',now()-interval '10 days',now()-interval '9 days',now(),0,0,'handler'
          FROM (VALUES ('COMPLETED'),('FAILED')) t(v);
        SELECT auth_retention_batch(gen_random_uuid(),'completed',10,'OPS-20');
        SELECT count(*) FROM outbox_record WHERE id='FAILED'""") == "1\n1", "误删失败消息")


def inventory(cid, mutation="", database="system"):
    # 表名和排序列只来自固定清单。逐行 JSONB 保留类型、NULL 和字段边界，库外只接收库级摘要。
    tables = {
        "auth": {
            "auth_account": "id", "oauth2_authorization": "id", "outbox_record": "id",
            "eagle_account_event_replay": "operation_id", "auth_replayed_snapshot": "operation_id",
            "auth_change_audit": "seq", "auth_change_archive": "seq",
        },
        "system": {
            "sys_tenant": "tenant_id", "sys_tenant_member": "tenant_id,account_id,id",
            "sys_file": "tenant_id,id", "sys_pending_file_upload": "tenant_id,file_id",
            "sys_upload_recovery_log": "tenant_id,seq", "sys_upload_replay": "tenant_id,operation_id",
            "sys_dead_letter": "id", "sys_amqp_quarantine": "fingerprint",
            "user_message_failure": "tenant_id,seq", "user_message": "tenant_id,id",
            "announcement": "tenant_id,id", "user_announcement_cursor": "tenant_id,user_id,id",
            "sys_change_audit": "seq", "sys_change_archive": "seq",
        },
    }
    for db, prefix in (("system", "sys"), ("auth", "auth")):
        for table, order in (("archive", "kind,source_id"), ("run", "request_id"),
                             ("hold", "kind,source_id"), ("policy", "kind")):
            tables[db][f"{prefix}_retention_{table}"] = order

    def digest(db, items):
        hashes = [
            f"""(SELECT jsonb_build_array('{table}', count(*),
                 encode(sha256(coalesce(string_agg(sha256(convert_to(to_jsonb(t)::text,'UTF8')),
                       ''::bytea ORDER BY {order}), ''::bytea)), 'hex')) FROM {table} t)"""
            for table, order in sorted(items.items())]
        # 同一语句共享快照，库级根摘要包含表名、基数和定长行摘要的有序组合。
        statement = "SELECT encode(sha256(convert_to(jsonb_build_array(" + ",".join(hashes) + ")::text,'UTF8')),'hex')"
        if mutation and database == db:
            statement = "BEGIN; " + mutation + "; " + statement + "; ROLLBACK;"
        value = sql(cid, db, "SET TIME ZONE 'UTC'; SET DateStyle='ISO, YMD'; " + statement)
        check(len(value) == 64 and all(c in "0123456789abcdef" for c in value), "摘要格式异常")
        return value
    return {db: digest(db, items) for db, items in tables.items()}


def verify_messages(cid, expected):
    changes = [
        ("system", "DELETE FROM sys_amqp_quarantine WHERE fingerprint='record'"),
        ("system", "DELETE FROM user_message WHERE biz_key='audit-1'"),
        ("system", "UPDATE user_announcement_cursor SET read_ids='' WHERE tenant_id='blue'"),
        ("system", "UPDATE sys_dead_letter SET payload='changed' WHERE event_id='event-72'"),
        ("auth", "UPDATE outbox_record SET record_key='changed' WHERE id='r'"),
        ("system", "UPDATE sys_file SET size=size+1 WHERE id=900"),
        ("system", "UPDATE user_message SET title='a',content='b|c' WHERE biz_key='audit-1'"),
        ("system", "UPDATE user_message SET is_read=true WHERE biz_key='audit-1'"),
    ]
    for db, change in changes:
        actual = inventory(cid, change, db)
        check(actual[db] != expected[db], "恢复摘要未识别差异 " + change.split()[0])
    check(inventory(cid) == expected, "消息差异注入必须回滚")
    return len(changes)


def verify_uploads(cid, expected):
    check(sql(cid, "system", """
        SELECT p.tenant_id,p.file_id,p.recovery_attempts,p.retained_at IS NOT NULL
        FROM sys_pending_file_upload p JOIN sys_file f ON f.tenant_id=p.tenant_id AND f.id=p.file_id
        WHERE f.deleted AND f.size=octet_length(p.payload) AND f.content_hash=encode(sha256(p.payload),'hex')
        ORDER BY p.file_id""") == "blue|901|0|f\nclosed|902|8|t\nblue|903|8|f", "暂存与文件元数据关联或预算异常")
    check(sql(cid, "system", """SELECT count(*) FROM sys_upload_recovery_log l JOIN sys_pending_file_upload p
        USING (tenant_id,file_id) WHERE l.state='RETAINED' AND p.retained_at IS NOT NULL""") == "1",
          "永久保留凭证缺失")
    for change in ("UPDATE sys_pending_file_upload SET payload=decode('04','hex') WHERE file_id=901",
                   "DELETE FROM sys_upload_recovery_log WHERE file_id=902 AND state='RETAINED'",
                   "UPDATE sys_pending_file_upload SET tenant_id='red' WHERE file_id=903",
                   "UPDATE sys_file SET deleted=false WHERE id=901",
                   "UPDATE sys_pending_file_upload SET recovery_attempts=0 WHERE file_id=903",
                   "UPDATE sys_pending_file_upload SET retained_at=NULL WHERE file_id=902"):
        check(inventory(cid, change) != expected, "对账漏检 " + change)
    check(inventory(cid) == expected, "负向验证未回滚")


def main():
    with ExitStack() as stack:
        pg, redis = (stack.enter_context(server(image)) for image in (PG, REDIS))
        exercise(pg)
        audit_history(pg)
        retention(pg)
        # 同一账号加入两租户，原始文件名、大小相同，内容不同，防止恢复时只按账号或文件名覆盖。
        sql(pg, "system", """
            INSERT INTO sys_tenant(tenant_id,name,status,create_time,max_members)
                VALUES ('red','fixture-red','ACTIVE',now(),5), ('closed','fixture-closed','DELETED',now(),5);
            INSERT INTO sys_tenant_member(tenant_id,account_id,status,owner,joined_at,create_time)
                VALUES ('red',72,'ACTIVE',true,now(),now());
            INSERT INTO sys_file(id,tenant_id,deleted,create_time,size,version,bucket,object_key,original_name,uploaded_by)
                VALUES(904,'red',false,now(),13,0,'smoke','red/fixture','example.txt','72');""")
        store = stack.enter_context(object_store())
        sql(pg, "system", """
            INSERT INTO sys_amqp_quarantine(fingerprint,queue_name,payload)
                VALUES ('record','review.dlq',decode('ab','hex'));
            INSERT INTO user_message(is_read,create_time,user_id,version,category,biz_key,title,content,tenant_id)
                VALUES(false,now(),72,0,'SYSTEM','audit-1','a|b','c','blue');
            INSERT INTO announcement(id,tenant_id,category,target_type,title,content,publish_time,
                                     revoked,publication_pending,create_time,version)
                VALUES (1,'blue','SYSTEM','ALL','fixture','one',now(),false,false,now(),0);
            INSERT INTO user_announcement_cursor(tenant_id,user_id,last_read_publish_time,create_time,version,read_ids)
                VALUES ('blue',72,now(),now(),0,'1');""")
        expected = inventory(pg)
        docker("exec", redis, "redis-cli", "SET", "token:blacklist:old-session", "1", "EX", "3600")
        for tenant, payload in PAYLOADS.items():
            docker("exec", pg, "mkdir", "-p", "/files/" + tenant)
            docker("exec", "-i", pg, "tee", f"/files/{tenant}/fixture", data=payload)
            docker("exec", "-i", store, "mc", "pipe", f"fixture/smoke/{tenant}/fixture", data=payload)
        # 备份窗口内暂停合成写入，记录最后一致点。快照之后再提交一个可量化的哨兵。
        snapshot = time.monotonic()
        docker("exec", redis, "redis-cli", "SAVE")
        rdb = docker("exec", redis, "cat", "/data/dump.rdb")
        dumps = {db: docker("exec", pg, "pg_dump", "-Fc", "-U", "postgres", "-d", db) for db in expected}
        objects = {tenant: docker("exec", store, "mc", "cat", f"fixture/smoke/{tenant}/fixture")
                   for tenant in PAYLOADS}
        files = docker("exec", pg, "tar", "cf", "-", "-C", "/files", *PAYLOADS)
        sql(pg, "auth", "UPDATE auth_account SET status='ACTIVE' WHERE id=72")
        sql(pg, "system", "DELETE FROM sys_file WHERE id=900")
        docker("exec", redis, "redis-cli", "FLUSHDB")
        start = time.monotonic()
        target, cache = (stack.enter_context(server(image)) for image in (PG, REDIS))
        restored = stack.enter_context(object_store())
        for tenant, content in objects.items():
            docker("exec", "-i", restored, "mc", "pipe", f"fixture/smoke/{tenant}/fixture", data=content)
        sql(target, "postgres", "CREATE ROLE observer; CREATE ROLE reader; CREATE DATABASE auth; CREATE DATABASE system;")
        for db, dump in dumps.items():
            docker("exec", "-i", target, "pg_restore", "--exit-on-error", "-U", "postgres", "-d", db, data=dump)
        docker("exec", "-i", target, "sh", "-ec", "mkdir /files; tar xf - -C /files", data=files)
        docker("exec", "-i", cache, "sh", "-ec", "cat > /data/dump.rdb; chown redis /data/dump.rdb", data=rdb)
        docker("restart", cache)
        wait(cache, REDIS)
        check(expected == inventory(target), "数据库恢复对账异常")
        verify_uploads(target, expected)
        additional_controls = verify_messages(target, expected)
        for tenant, expected_payload in PAYLOADS.items():
            # 按恢复后的成员和文件元数据寻址，校验两种存储都返回该租户的内容。
            key = sql(target, "system", """SELECT f.object_key FROM sys_file f
                JOIN sys_tenant_member m ON f.tenant_id=m.tenant_id AND f.uploaded_by=m.account_id::text
                WHERE m.tenant_id=:'tenant' AND m.account_id=72 AND f.original_name='example.txt'
                AND f.bucket='smoke' AND f.deleted=false AND f.size=13""", "tenant=" + tenant)
            check(key == tenant + "/fixture", "恢复后租户与对象键不匹配")
            check(docker("exec", target, "cat", "/files/" + key) == expected_payload, "本地文件内容不匹配")
            check(docker("exec", restored, "mc", "cat", "fixture/smoke/" + key) == expected_payload,
                  "共享对象内容不匹配")
        check(docker("exec", cache, "redis-cli", "GET", "token:blacklist:old-session").strip() == b"1", "撤销状态丢失")
        check(sql(target, "auth", "SELECT count(*) FROM oauth2_authorization") == "0", "已失效授权恢复")
        check(sql(target, "auth", "SELECT status FROM auth_account WHERE id=72") == "FROZEN", "丢失恢复点")
        sql(target, "system", "UPDATE sys_tenant SET status='ACTIVE' WHERE tenant_id='blue'")
        elapsed = time.monotonic() - start
        check(start-snapshot <= 300 and elapsed <= 7200, "恢复超出目标")
        sizes = sum(map(len, objects.values()))
        hashes = {tenant: hashlib.sha256(value).hexdigest() for tenant, value in objects.items()}
        check(len(set(hashes.values())) == len(PAYLOADS), "不同租户恢复成了同一内容")
        print(json.dumps(dict(negative_controls=6 + additional_controls, staged=3, database_hash=expected, file_sha256=hashes["blue"], tenant_file_sha256=hashes,
              backup_bytes=sum(map(len,dumps.values()))+len(rdb)+len(files)+sizes, minio_bytes=sizes,
              rpo_seconds=round(start-snapshot,3), rto_seconds=round(elapsed,3), after_snapshot_changes_excluded=2)))


if __name__ == "__main__":
    main()
