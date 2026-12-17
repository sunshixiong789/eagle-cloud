-- 关键变更与审计同事务。只保留允许的元数据，凭据、原始参数和异常文本不进入审计表。
CREATE TABLE sys_change_audit (
    seq bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    recorded_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    relation_name text NOT NULL,
    operation text NOT NULL,
    subject_id bigint NOT NULL,
    role_id bigint,
    tenant_id varchar(64),
    actor_id bigint,
    db_principal text NOT NULL DEFAULT session_user
);
CREATE INDEX sys_change_audit_time ON sys_change_audit(recorded_at, seq);
CREATE TABLE sys_change_archive (LIKE sys_change_audit INCLUDING CONSTRAINTS INCLUDING INDEXES);
ALTER TABLE sys_change_archive ADD COLUMN archived_at timestamptz NOT NULL DEFAULT clock_timestamp();

CREATE FUNCTION sys_audit_change() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    item jsonb;
BEGIN
    IF TG_OP = 'DELETE' THEN
        item := to_jsonb(OLD);
    ELSE
        item := to_jsonb(NEW);
    END IF;
    INSERT INTO sys_change_audit(relation_name, operation, subject_id, role_id, tenant_id, actor_id)
    VALUES (TG_TABLE_NAME, TG_OP, coalesce(item->>'id', item->>'member_id', item->>'user_id')::bigint,
            (item->>'role_id')::bigint, item->>'tenant_id',
            CASE TG_OP WHEN 'INSERT' THEN (item->>'create_by')::bigint
                       WHEN 'UPDATE' THEN (item->>'update_by')::bigint END);
    RETURN NULL;
END;
$$;
CREATE TRIGGER sys_tenant_audit_change AFTER INSERT OR UPDATE OR DELETE ON sys_tenant
    FOR EACH ROW EXECUTE FUNCTION sys_audit_change();
CREATE TRIGGER sys_tenant_member_audit_change AFTER INSERT OR UPDATE OR DELETE ON sys_tenant_member
    FOR EACH ROW EXECUTE FUNCTION sys_audit_change();
CREATE TRIGGER sys_tenant_member_role_audit_change AFTER INSERT OR UPDATE OR DELETE ON sys_tenant_member_role
    FOR EACH ROW EXECUTE FUNCTION sys_audit_change();
CREATE TRIGGER sys_user_role_audit_change AFTER INSERT OR UPDATE OR DELETE ON sys_user_role
    FOR EACH ROW EXECUTE FUNCTION sys_audit_change();
CREATE TRIGGER sys_role_audit_change AFTER INSERT OR UPDATE OR DELETE ON sys_role
    FOR EACH ROW EXECUTE FUNCTION sys_audit_change();
CREATE TRIGGER sys_user_audit_change AFTER INSERT OR UPDATE OR DELETE ON sys_user
    FOR EACH ROW EXECUTE FUNCTION sys_audit_change();
CREATE TRIGGER sys_dict_audit_change AFTER INSERT OR UPDATE OR DELETE ON sys_dict
    FOR EACH ROW EXECUTE FUNCTION sys_audit_change();
CREATE TRIGGER sys_dict_item_audit_change AFTER INSERT OR UPDATE OR DELETE ON sys_dict_item
    FOR EACH ROW EXECUTE FUNCTION sys_audit_change();

-- 每次最多归档 500 行，只处理 90 天以前的记录，回滚时原表和归档表同步恢复。
CREATE FUNCTION sys_archive_changes() RETURNS bigint LANGUAGE sql AS $$
    WITH moved AS (
        DELETE FROM sys_change_audit WHERE seq IN (
            SELECT seq FROM sys_change_audit WHERE recorded_at < now() - interval '90 days'
            ORDER BY recorded_at, seq LIMIT 500 FOR UPDATE SKIP LOCKED
        ) RETURNING *
    ), stored AS (
        INSERT INTO sys_change_archive(seq, recorded_at, relation_name, operation,
            subject_id, role_id, tenant_id, actor_id, db_principal)
        SELECT * FROM moved RETURNING seq
    ) SELECT count(*) FROM stored;
$$;
REVOKE ALL ON FUNCTION sys_archive_changes() FROM PUBLIC;

CREATE TABLE user_message_failure (
    seq bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    event_id varchar(64) NOT NULL, tenant_id varchar(64), total_attempts integer NOT NULL,
    create_time timestamp NOT NULL DEFAULT LOCALTIMESTAMP
);
CREATE UNIQUE INDEX user_message_failure_event ON user_message_failure(event_id, tenant_id) NULLS NOT DISTINCT;
CREATE INDEX sys_dead_letter_event ON sys_dead_letter(event_id);
CREATE VIEW sys_operations_event AS
SELECT event_id, tag, status, total_attempts, create_time, resolved_at FROM sys_dead_letter
UNION ALL
SELECT event_id, 'user_message_send', 'FAILED', total_attempts, create_time, NULL FROM user_message_failure;

ALTER TABLE sys_pending_file_upload ADD COLUMN recovery_attempts integer NOT NULL DEFAULT 0;
CREATE TABLE sys_upload_recovery_log (
    seq bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tenant_id varchar(64) NOT NULL, file_id bigint NOT NULL, attempt integer NOT NULL,
    state varchar(16) NOT NULL, occurred_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
CREATE INDEX sys_upload_recovery_file ON sys_upload_recovery_log(tenant_id, file_id, seq);

CREATE FUNCTION sys_track_upload_recovery() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        IF OLD.recovery_attempts > 0 THEN
            INSERT INTO sys_upload_recovery_log(tenant_id, file_id, attempt, state)
            VALUES (OLD.tenant_id, OLD.file_id, OLD.recovery_attempts, 'PUBLISHED');
        END IF;
    ELSIF NEW.recovery_attempts > OLD.recovery_attempts THEN
        INSERT INTO sys_upload_recovery_log(tenant_id, file_id, attempt, state)
        VALUES (NEW.tenant_id, NEW.file_id, NEW.recovery_attempts, 'CLAIMED');
    END IF;
    RETURN NULL;
END;
$$;
CREATE TRIGGER sys_upload_recovery AFTER UPDATE OF recovery_attempts OR DELETE ON sys_pending_file_upload
    FOR EACH ROW EXECUTE FUNCTION sys_track_upload_recovery();

-- 只有租约已过且预算耗尽的任务可进入新一轮。运维只看状态，不读原始字节。
CREATE VIEW sys_upload_operations AS
SELECT tenant_id, file_id, recovery_attempts, retry_at,
       recovery_attempts >= 8 AND retry_at <= LOCALTIMESTAMP AS exhausted
FROM sys_pending_file_upload;
CREATE TABLE sys_upload_replay (
    operation_id uuid PRIMARY KEY, tenant_id varchar(64) NOT NULL, file_id bigint NOT NULL,
    operator_name text NOT NULL DEFAULT session_user, ticket varchar(128) NOT NULL,
    requested_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
CREATE FUNCTION sys_retry_upload(request_id uuid, tenant varchar, target_id bigint, reason text)
RETURNS boolean LANGUAGE plpgsql SECURITY INVOKER AS $$
BEGIN
    IF request_id IS NULL OR reason IS NULL OR btrim(reason) = '' THEN RETURN false; END IF;
    PERFORM 1 FROM sys_pending_file_upload WHERE file_id = target_id AND tenant_id = tenant
        AND recovery_attempts >= 8 AND retry_at <= LOCALTIMESTAMP FOR UPDATE;
    IF NOT FOUND THEN RETURN false; END IF;
    INSERT INTO sys_upload_replay(operation_id, tenant_id, file_id, ticket)
    VALUES (request_id, tenant, target_id, reason) ON CONFLICT (operation_id) DO NOTHING;
    IF NOT FOUND THEN RETURN false; END IF;
    UPDATE sys_pending_file_upload SET recovery_attempts = 0, version = version + 1
    WHERE file_id = target_id AND tenant_id = tenant;
    RETURN true;
END;
$$;
REVOKE ALL ON FUNCTION sys_retry_upload(uuid, varchar, bigint, text) FROM PUBLIC;
