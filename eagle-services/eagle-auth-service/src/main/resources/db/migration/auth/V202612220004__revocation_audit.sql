-- 历史撤销的来源和责任人保持 NULL，不使用当前操作者回填。
ALTER TABLE auth_change_audit ADD COLUMN request_id text, ADD COLUMN action text;
ALTER TABLE auth_change_archive ADD COLUMN request_id text, ADD COLUMN action text;
CREATE INDEX auth_change_request ON auth_change_audit(request_id) WHERE request_id IS NOT NULL;
CREATE INDEX auth_archive_request ON auth_change_archive(request_id) WHERE request_id IS NOT NULL;

CREATE OR REPLACE FUNCTION auth_audit_change() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    item jsonb := CASE WHEN TG_OP='DELETE' THEN to_jsonb(OLD) ELSE to_jsonb(NEW) END;
    actor bigint := nullif(current_setting('eagle.actor', true), '')::bigint;
    reason text := nullif(current_setting('eagle.revocation', true), '');
BEGIN
    INSERT INTO auth_change_audit(relation_name, operation, subject_id, tenant_id, actor_id, request_id, action)
    VALUES (TG_TABLE_NAME, TG_OP,
        CASE WHEN TG_TABLE_NAME = 'oauth2_authorization' THEN encode(sha256(convert_to(item->>'id','UTF8')), 'hex')
             ELSE item->>'id' END, item->>'tenant_id',
        coalesce(actor, CASE TG_OP WHEN 'INSERT' THEN (item->>'create_by')::bigint
                                   WHEN 'UPDATE' THEN (item->>'update_by')::bigint END),
        nullif(current_setting('eagle.request', true), ''),
        CASE WHEN TG_TABLE_NAME <> 'oauth2_authorization' THEN TG_OP
             WHEN reason IN ('STAFF_REVOKE','USER_LOGOUT','BACKGROUND_CLEANUP') THEN reason
             ELSE 'UNATTRIBUTED_REVOKE' END);
    RETURN NULL;
END;
$$;

CREATE VIEW auth_change_history WITH (security_invoker=true) AS
    SELECT a.*, false AS archived FROM auth_change_audit a
    UNION ALL
    SELECT seq, recorded_at, relation_name, operation, subject_id, tenant_id, actor_id, db_principal,
           request_id, action, true FROM auth_change_archive;
REVOKE ALL ON auth_change_history FROM PUBLIC;

CREATE OR REPLACE FUNCTION auth_retention_batch(req uuid, category text, batch_size integer, reason text)
RETURNS integer LANGUAGE plpgsql SECURITY INVOKER AS $$
DECLARE
    cutoff_at timestamptz;
    amount integer;
BEGIN
    IF req IS NULL OR batch_size IS NULL OR batch_size NOT BETWEEN 1 AND 500
            OR reason IS NULL OR btrim(reason) = '' THEN
        RAISE EXCEPTION 'invalid retention request';
    END IF;
    -- 单体部署的共享审计表统一由 System 管理，避免两套策略互相绕过。
    IF category = 'audit' AND to_regclass('sys_retention_policy') IS NOT NULL THEN
        RETURN 0;
    END IF;
    SELECT now() - make_interval(days => keep_days) INTO cutoff_at FROM auth_retention_policy
        WHERE kind = category AND NOT paused FOR UPDATE;
    IF NOT FOUND THEN RETURN 0; END IF;
    -- 与保留例外的变更互斥，审批完成后新批次必能读取到例外。
    LOCK TABLE auth_retention_hold IN SHARE MODE;
    INSERT INTO auth_retention_run(request_id, kind, ticket, cutoff)
        VALUES (req, category, reason, cutoff_at) ON CONFLICT (request_id) DO NOTHING;
    IF NOT FOUND THEN RETURN 0; END IF;
    CASE category
        WHEN 'changes' THEN
            WITH candidates AS (
                SELECT s.seq FROM auth_change_audit s
                WHERE recorded_at < cutoff_at AND true
                    AND NOT EXISTS (SELECT 1 FROM auth_retention_hold h
                        WHERE h.kind = category AND h.source_id = s.seq::text)
                ORDER BY recorded_at, s.seq LIMIT batch_size FOR UPDATE OF s SKIP LOCKED
            ), moved AS (
                DELETE FROM auth_change_audit s USING candidates c WHERE s.seq = c.seq RETURNING s.*
            )
            INSERT INTO auth_change_archive(seq, recorded_at, relation_name, operation, subject_id, tenant_id, actor_id, db_principal, request_id, action)
                SELECT * FROM moved;
        WHEN 'audit' THEN
            WITH candidates AS (
                SELECT s.id FROM eagle_audit_log s
                WHERE occurred_at < cutoff_at AND true
                    AND NOT EXISTS (SELECT 1 FROM auth_retention_hold h
                        WHERE h.kind = category AND h.source_id = s.id::text)
                ORDER BY occurred_at, s.id LIMIT batch_size FOR UPDATE OF s SKIP LOCKED
            ), moved AS (
                DELETE FROM eagle_audit_log s USING candidates c WHERE s.id = c.id RETURNING s.*
            )
            INSERT INTO auth_retention_archive(kind, source_id, request_id, snapshot)
                SELECT category, m.id::text, req, to_jsonb(m) FROM moved m;
        WHEN 'completed' THEN
            WITH candidates AS (
                SELECT s.id FROM outbox_record s
                WHERE completed_at < cutoff_at AND status = 'COMPLETED'
                    AND NOT EXISTS (SELECT 1 FROM auth_retention_hold h
                        WHERE h.kind = category AND h.source_id = s.id::text)
                ORDER BY completed_at, s.id LIMIT batch_size FOR UPDATE OF s SKIP LOCKED
            ), moved AS (
                DELETE FROM outbox_record s USING candidates c WHERE s.id = c.id RETURNING s.*
            )
            INSERT INTO auth_retention_archive(kind, source_id, request_id, snapshot)
                SELECT category, m.id::text, req, to_jsonb(m) FROM moved m;
    END CASE;
    GET DIAGNOSTICS amount = ROW_COUNT;
    UPDATE auth_retention_run SET moved = amount WHERE request_id = req;
    RETURN amount;
END;
$$;
