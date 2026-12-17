-- 每个数据所有者独立授权，默认暂停。只移动到受限归档，不销毁原始记录。
CREATE TABLE sys_retention_policy (
    kind text PRIMARY KEY, keep_days integer NOT NULL, paused boolean NOT NULL DEFAULT true,
    CHECK ((kind = 'changes' AND keep_days >= 90) OR
        (kind = 'audit' AND keep_days >= 180) OR
        (kind = 'login' AND keep_days >= 90) OR
        (kind = 'runtime' AND keep_days >= 30))
);
INSERT INTO sys_retention_policy(kind, keep_days) VALUES
    ('changes', 90),
    ('audit', 180),
    ('login', 90),
    ('runtime', 30);
CREATE TABLE sys_retention_hold (
    kind text NOT NULL, source_id text NOT NULL, ticket text NOT NULL CHECK (btrim(ticket) <> ''),
    PRIMARY KEY(kind, source_id)
);
CREATE TABLE sys_retention_run (
    request_id uuid PRIMARY KEY, kind text NOT NULL, ticket text NOT NULL,
    executed_by text NOT NULL DEFAULT session_user, executed_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    cutoff timestamptz NOT NULL, moved integer NOT NULL DEFAULT 0
);
CREATE TABLE sys_retention_archive (
    kind text NOT NULL, source_id text NOT NULL, request_id uuid NOT NULL,
    archived_at timestamptz NOT NULL DEFAULT clock_timestamp(), snapshot jsonb NOT NULL,
    PRIMARY KEY(kind, source_id)
);

CREATE FUNCTION sys_retention_batch(req uuid, category text, batch_size integer, reason text)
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
            INSERT INTO sys_change_archive(seq, recorded_at, relation_name, operation, subject_id, role_id, tenant_id, actor_id, db_principal)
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
REVOKE ALL ON FUNCTION sys_retention_batch(uuid, text, integer, text) FROM PUBLIC;

-- 历史运维入口也检查暂停、保留例外并记录执行批次。
CREATE OR REPLACE FUNCTION sys_archive_changes() RETURNS bigint LANGUAGE sql AS $$
    SELECT sys_retention_batch(gen_random_uuid(), 'changes', 500, 'legacy-archive')::bigint;
$$;
