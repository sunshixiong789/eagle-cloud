CREATE TABLE eagle_outbox_retired_record
(
    record_id      VARCHAR(255) PRIMARY KEY,
    handler_id     VARCHAR(1000)            NOT NULL,
    archived_at    TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    reason         TEXT                     NOT NULL CHECK (btrim(reason) <> ''),
    record_data    JSONB                    NOT NULL
);

-- 只迁出已确认退役的失败改号记录。归档失败时删除随事务回滚。
CREATE FUNCTION eagle_archive_retired_phone_change(target_id VARCHAR, disposition_reason TEXT)
RETURNS BIGINT
LANGUAGE SQL
AS $$
    WITH moved AS (
        DELETE FROM outbox_record
        WHERE id = target_id AND handler_id = 'auth.account.phone-changed' AND status = 'FAILED'
        RETURNING *
    ), archived AS (
        INSERT INTO eagle_outbox_retired_record (record_id, handler_id, reason, record_data)
        SELECT moved.id, moved.handler_id, disposition_reason, to_jsonb(moved) FROM moved
        RETURNING record_id
    )
    SELECT count(*) FROM archived;
$$;
