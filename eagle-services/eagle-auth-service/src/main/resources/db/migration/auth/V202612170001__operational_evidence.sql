-- 关键变更与审计同事务。只保留允许的元数据，凭据、原始参数和异常文本不进入审计表。
CREATE TABLE auth_change_audit (
    seq bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    recorded_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    relation_name text NOT NULL,
    operation text NOT NULL,
    subject_id text NOT NULL,
    tenant_id varchar(64),
    actor_id bigint,
    db_principal text NOT NULL DEFAULT session_user
);
CREATE INDEX auth_change_audit_time ON auth_change_audit(recorded_at, seq);
CREATE TABLE auth_change_archive (LIKE auth_change_audit INCLUDING CONSTRAINTS INCLUDING INDEXES);
ALTER TABLE auth_change_archive ADD COLUMN archived_at timestamptz NOT NULL DEFAULT clock_timestamp();

CREATE FUNCTION auth_audit_change() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    item jsonb;
BEGIN
    IF TG_OP = 'DELETE' THEN
        item := to_jsonb(OLD);
    ELSE
        item := to_jsonb(NEW);
    END IF;
    INSERT INTO auth_change_audit(relation_name, operation, subject_id, tenant_id, actor_id)
    VALUES (TG_TABLE_NAME, TG_OP,
            CASE WHEN TG_TABLE_NAME = 'oauth2_authorization' THEN encode(sha256(convert_to(item->>'id','UTF8')), 'hex')
                 ELSE item->>'id' END, item->>'tenant_id',
            CASE TG_OP WHEN 'INSERT' THEN (item->>'create_by')::bigint
                       WHEN 'UPDATE' THEN (item->>'update_by')::bigint END);
    RETURN NULL;
END;
$$;
CREATE TRIGGER oauth2_authorization_revoked AFTER DELETE ON oauth2_authorization
    FOR EACH ROW EXECUTE FUNCTION auth_audit_change();
CREATE TRIGGER auth_account_audit_change AFTER INSERT OR UPDATE OR DELETE ON auth_account
    FOR EACH ROW EXECUTE FUNCTION auth_audit_change();
CREATE TRIGGER oauth2_client_audit_change AFTER INSERT OR UPDATE OR DELETE ON oauth2_client
    FOR EACH ROW EXECUTE FUNCTION auth_audit_change();

-- 每次最多归档 500 行，只处理 90 天以前的记录，回滚时原表和归档表同步恢复。
CREATE FUNCTION auth_archive_changes() RETURNS bigint LANGUAGE sql AS $$
    WITH moved AS (
        DELETE FROM auth_change_audit WHERE seq IN (
            SELECT seq FROM auth_change_audit WHERE recorded_at < now() - interval '90 days'
            ORDER BY recorded_at, seq LIMIT 500 FOR UPDATE SKIP LOCKED
        ) RETURNING *
    ), stored AS (
        INSERT INTO auth_change_archive(seq, recorded_at, relation_name, operation,
            subject_id, tenant_id, actor_id, db_principal)
        SELECT * FROM moved RETURNING seq
    ) SELECT count(*) FROM stored;
$$;
REVOKE ALL ON FUNCTION auth_archive_changes() FROM PUBLIC;

-- 遗留文本或缺字段记录保留在源表，不把异常或载荷交给运维只读角色。
CREATE VIEW auth_operations_event AS
SELECT id AS record_id,
       CASE WHEN payload IS JSON THEN payload::jsonb #>> '{identity,eventId}' END AS event_id,
       handler_id, status, failure_count, created_at, next_retry_at, completed_at
FROM outbox_record
WHERE handler_id IN ('auth.account.registered', 'auth.account.deleted', 'auth.account.phone-changed');
CREATE INDEX auth_event_lookup ON outbox_record
    ((CASE WHEN payload IS JSON THEN payload::jsonb #>> '{identity,eventId}' END));
