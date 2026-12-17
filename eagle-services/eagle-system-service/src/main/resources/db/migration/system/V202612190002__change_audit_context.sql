-- 旧记录保持原样。按字段白名单记录差异，禁止复制请求、用户资料或凭据。
ALTER TABLE sys_change_audit ADD COLUMN request_id text, ADD COLUMN action text,
    ADD COLUMN before_state jsonb, ADD COLUMN after_state jsonb;
ALTER TABLE sys_change_archive ADD COLUMN request_id text, ADD COLUMN action text,
    ADD COLUMN before_state jsonb, ADD COLUMN after_state jsonb;
CREATE INDEX idx_change_request ON sys_change_audit(request_id) WHERE request_id IS NOT NULL;
CREATE INDEX idx_archive_request ON sys_change_archive(request_id) WHERE request_id IS NOT NULL;

CREATE FUNCTION sys_change_fields(item jsonb) RETURNS jsonb LANGUAGE sql IMMUTABLE STRICT AS $$
    SELECT coalesce(jsonb_object_agg(key, value), '{}'::jsonb)
    FROM jsonb_each(item) WHERE key IN ('status','owner','role_id','account_id','role_code','member_id',
        'tenant_id','user_id','data_scope','max_members','closure_due_at','expire_time','expires_at');
$$;

CREATE OR REPLACE FUNCTION sys_audit_change() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    before_data jsonb := CASE WHEN TG_OP <> 'INSERT' THEN to_jsonb(OLD) END;
    after_data jsonb := CASE WHEN TG_OP <> 'DELETE' THEN to_jsonb(NEW) END;
    item jsonb := coalesce(after_data, before_data);
    target_tenant text := item->>'tenant_id';
    intent text := TG_OP;
    actor bigint := nullif(current_setting('eagle.actor', true), '')::bigint;
BEGIN
    IF TG_TABLE_NAME = 'sys_tenant_member_role' THEN
        SELECT tenant_id INTO target_tenant FROM sys_tenant_member WHERE id=(item->>'member_id')::bigint;
        intent := CASE TG_OP WHEN 'DELETE' THEN 'REVOKE_ROLE' ELSE 'GRANT_ROLE' END;
    ELSIF TG_TABLE_NAME = 'sys_user_role' THEN
        SELECT tenant_id INTO target_tenant FROM sys_role WHERE id=(item->>'role_id')::bigint;
    ELSIF TG_TABLE_NAME = 'sys_tenant' AND TG_OP = 'UPDATE' THEN
        intent := CASE
            WHEN after_data->>'status' = 'DELETED' AND before_data->>'status' <> 'DELETED' THEN 'COMPLETE_CLOSURE'
            WHEN before_data->>'closure_due_at' IS NULL AND after_data->>'closure_due_at' IS NOT NULL THEN 'REQUEST_CLOSURE'
            WHEN before_data->>'closure_due_at' IS NOT NULL AND after_data->>'closure_due_at' IS NULL THEN 'CANCEL_CLOSURE'
            WHEN before_data->>'status' IS DISTINCT FROM after_data->>'status' THEN 'STATUS_CHANGE'
            ELSE TG_OP END;
    END IF;
    INSERT INTO sys_change_audit(relation_name, operation, subject_id, role_id, tenant_id, actor_id,
                                 request_id, action, before_state, after_state)
    VALUES (TG_TABLE_NAME, TG_OP, coalesce(item->>'id', item->>'member_id', item->>'user_id')::bigint,
            (item->>'role_id')::bigint, target_tenant,
            coalesce(actor, CASE TG_OP WHEN 'INSERT' THEN (item->>'create_by')::bigint
                                       WHEN 'UPDATE' THEN (item->>'update_by')::bigint END),
            nullif(current_setting('eagle.request', true), ''), intent,
            sys_change_fields(before_data), sys_change_fields(after_data));
    RETURN NULL;
END;
$$;

CREATE VIEW sys_change_history WITH (security_invoker=true) AS
    SELECT a.*, false AS archived FROM sys_change_audit a
    UNION ALL
    SELECT seq, recorded_at, relation_name, operation, subject_id, role_id, tenant_id, actor_id, db_principal,
           request_id, action, before_state, after_state, true FROM sys_change_archive;
REVOKE ALL ON sys_change_history FROM PUBLIC;

CREATE OR REPLACE FUNCTION sys_retention_batch(req uuid, category text, batch_size integer, reason text)
RETURNS integer LANGUAGE plpgsql SECURITY INVOKER AS $$
DECLARE
    cutoff_at timestamptz;
    amount integer;
BEGIN
    IF req IS NULL OR batch_size IS NULL OR batch_size NOT BETWEEN 1 AND 500
            OR reason IS NULL OR btrim(reason) = '' THEN
        RAISE EXCEPTION 'invalid retention request';
    END IF;
    SELECT now() - make_interval(days => keep_days) INTO cutoff_at FROM sys_retention_policy
        WHERE kind = category AND NOT paused FOR UPDATE;
    IF NOT FOUND THEN RETURN 0; END IF;
    -- 与保留例外的变更互斥，审批完成后新批次必能读取到例外。
    LOCK TABLE sys_retention_hold IN SHARE MODE;
    INSERT INTO sys_retention_run(request_id, kind, ticket, cutoff)
        VALUES (req, category, reason, cutoff_at) ON CONFLICT (request_id) DO NOTHING;
    IF NOT FOUND THEN RETURN 0; END IF;
    CASE category
        WHEN 'changes' THEN
            WITH candidates AS (
                SELECT s.seq FROM sys_change_audit s
                WHERE recorded_at < cutoff_at AND true
                    AND NOT EXISTS (SELECT 1 FROM sys_retention_hold h
                        WHERE h.kind = category AND h.source_id = s.seq::text)
                ORDER BY recorded_at, s.seq LIMIT batch_size FOR UPDATE OF s SKIP LOCKED
            ), moved AS (
                DELETE FROM sys_change_audit s USING candidates c WHERE s.seq = c.seq RETURNING s.*
            )
            INSERT INTO sys_change_archive(seq, recorded_at, relation_name, operation, subject_id, role_id, tenant_id, actor_id, db_principal, request_id, action, before_state, after_state)
                SELECT * FROM moved;
        WHEN 'audit' THEN
            WITH candidates AS (
                SELECT s.id FROM eagle_audit_log s
                WHERE occurred_at < cutoff_at AND true
                    AND NOT EXISTS (SELECT 1 FROM sys_retention_hold h
                        WHERE h.kind = category AND h.source_id = s.id::text)
                ORDER BY occurred_at, s.id LIMIT batch_size FOR UPDATE OF s SKIP LOCKED
            ), moved AS (
                DELETE FROM eagle_audit_log s USING candidates c WHERE s.id = c.id RETURNING s.*
            )
            INSERT INTO sys_retention_archive(kind, source_id, request_id, snapshot)
                SELECT category, m.id::text, req, to_jsonb(m) FROM moved m;
        WHEN 'login' THEN
            WITH candidates AS (
                SELECT s.id FROM sys_log s
                WHERE create_time < cutoff_at AND log_type IN ('LOGIN','LOGOUT')
                    AND NOT EXISTS (SELECT 1 FROM sys_retention_hold h
                        WHERE h.kind = category AND h.source_id = s.id::text)
                ORDER BY create_time, s.id LIMIT batch_size FOR UPDATE OF s SKIP LOCKED
            ), moved AS (
                DELETE FROM sys_log s USING candidates c WHERE s.id = c.id RETURNING s.*
            )
            INSERT INTO sys_retention_archive(kind, source_id, request_id, snapshot)
                SELECT category, m.id::text, req, to_jsonb(m) FROM moved m;
        WHEN 'runtime' THEN
            WITH candidates AS (
                SELECT s.id FROM sys_log s
                WHERE create_time < cutoff_at AND log_type NOT IN ('LOGIN','LOGOUT')
                    AND NOT EXISTS (SELECT 1 FROM sys_retention_hold h
                        WHERE h.kind = category AND h.source_id = s.id::text)
                ORDER BY create_time, s.id LIMIT batch_size FOR UPDATE OF s SKIP LOCKED
            ), moved AS (
                DELETE FROM sys_log s USING candidates c WHERE s.id = c.id RETURNING s.*
            )
            INSERT INTO sys_retention_archive(kind, source_id, request_id, snapshot)
                SELECT category, m.id::text, req, to_jsonb(m) FROM moved m;
    END CASE;
    GET DIAGNOSTICS amount = ROW_COUNT;
    UPDATE sys_retention_run SET moved = amount WHERE request_id = req;
    RETURN amount;
END;
$$;
