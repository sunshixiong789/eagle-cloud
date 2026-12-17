CREATE TABLE sys_amqp_quarantine (
    fingerprint varchar(64) PRIMARY KEY,
    queue_name varchar(255) NOT NULL,
    payload bytea NOT NULL,
    captured_at timestamptz NOT NULL DEFAULT now(),
    replay_event_id varchar(64),
    resolved_by text,
    resolved_at timestamptz,
    CONSTRAINT ck_quarantine_resolution CHECK (
        (resolved_at IS NULL AND resolved_by IS NULL AND replay_event_id IS NULL)
        OR (resolved_at IS NOT NULL AND resolved_by IS NOT NULL AND length(replay_event_id) > 0
            AND replay_event_id IS NOT NULL))
);
REVOKE ALL ON sys_amqp_quarantine FROM PUBLIC;

-- 只在原服务审计重放且本地业务结果已核对后确认，不接收或直接执行损坏载荷。
CREATE FUNCTION sys_resolve_account_quarantine(digest varchar, original_event uuid, account bigint)
RETURNS boolean LANGUAGE plpgsql SECURITY INVOKER AS $$
BEGIN
    IF original_event IS NULL OR account IS NULL OR account <= 0 THEN RETURN false; END IF;
    UPDATE sys_amqp_quarantine q
       SET replay_event_id=original_event::text, resolved_by=session_user, resolved_at=clock_timestamp()
     WHERE q.fingerprint=digest AND q.resolved_at IS NULL AND (
        (right(q.queue_name, length('.system_account_registered.dlq')) = '.system_account_registered.dlq'
            AND EXISTS (SELECT 1 FROM sys_user WHERE account_id=account))
        OR (right(q.queue_name, length('.system_account_deleted.dlq')) = '.system_account_deleted.dlq'
            AND EXISTS (SELECT 1 FROM sys_account_lifecycle WHERE account_id=account AND deleted)));
    RETURN FOUND;
END;
$$;
REVOKE ALL ON FUNCTION sys_resolve_account_quarantine(varchar, uuid, bigint) FROM PUBLIC;
