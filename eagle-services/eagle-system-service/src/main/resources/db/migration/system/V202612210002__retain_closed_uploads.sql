ALTER TABLE sys_pending_file_upload ADD COLUMN retained_at timestamp;
CREATE INDEX sys_pending_file_upload_due ON sys_pending_file_upload(retry_at, id)
    WHERE retained_at IS NULL AND recovery_attempts < 8;
CREATE INDEX sys_pending_file_upload_exhausted ON sys_pending_file_upload(retry_at, create_time)
    WHERE retained_at IS NULL AND recovery_attempts >= 8;

CREATE FUNCTION sys_retain_closed_upload() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    INSERT INTO sys_upload_recovery_log(tenant_id, file_id, attempt, state)
    VALUES (NEW.tenant_id, NEW.file_id, NEW.recovery_attempts, 'RETAINED');
    RETURN NULL;
END;
$$;
CREATE TRIGGER sys_retain_closed_upload AFTER UPDATE OF retained_at ON sys_pending_file_upload
    FOR EACH ROW WHEN (OLD.retained_at IS NULL AND NEW.retained_at IS NOT NULL)
    EXECUTE FUNCTION sys_retain_closed_upload();

CREATE OR REPLACE VIEW sys_upload_operations AS
SELECT tenant_id, file_id, recovery_attempts, retry_at,
       retained_at IS NULL AND recovery_attempts >= 8 AND retry_at <= LOCALTIMESTAMP AS exhausted, retained_at
FROM sys_pending_file_upload;

CREATE OR REPLACE FUNCTION sys_retry_upload(request_id uuid, tenant varchar, target_id bigint, reason text)
RETURNS boolean LANGUAGE plpgsql SECURITY INVOKER AS $$
BEGIN
    IF request_id IS NULL OR reason IS NULL OR btrim(reason) = '' THEN RETURN false; END IF;
    PERFORM 1 FROM sys_pending_file_upload WHERE file_id = target_id AND tenant_id = tenant
        AND retained_at IS NULL AND recovery_attempts >= 8 AND retry_at <= LOCALTIMESTAMP FOR UPDATE;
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
