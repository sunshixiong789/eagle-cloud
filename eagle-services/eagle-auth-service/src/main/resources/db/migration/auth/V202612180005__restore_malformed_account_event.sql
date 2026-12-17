-- 只允许从可信备份恢复身份，账号归属、事件类型和当前账号状态仍由原重放函数校验。
CREATE FUNCTION eagle_restore_account_event(request_id uuid, target_id varchar, damaged_sha text,
    original_event uuid, occurred_on timestamp, reason_text text)
RETURNS boolean LANGUAGE plpgsql SECURITY INVOKER AS $$
DECLARE
    original outbox_record%ROWTYPE;
    body jsonb;
BEGIN
    IF original_event IS NULL OR occurred_on IS NULL OR damaged_sha IS NULL THEN
        RETURN false;
    END IF;
    SELECT * INTO original FROM outbox_record WHERE id = target_id FOR UPDATE;
    IF NOT FOUND OR original.status <> 'FAILED'
        OR original.failure_reason IS DISTINCT FROM 'MALFORMED_PAYLOAD'
        OR encode(sha256(convert_to(original.payload, 'UTF8')), 'hex') <> damaged_sha THEN
        RETURN false;
    END IF;
    body := jsonb_build_object('identity', jsonb_build_object('eventId', original_event, 'occurredOn', occurred_on));
    UPDATE outbox_record SET payload = body::text WHERE id = target_id;
    IF NOT eagle_replay_account_event(request_id, target_id, original_event::varchar, reason_text) THEN
        UPDATE outbox_record SET payload = original.payload WHERE id = target_id;
        RETURN false;
    END IF;
    UPDATE eagle_account_event_replay SET previous_payload_sha256 = damaged_sha WHERE operation_id = request_id;
    RETURN true;
END;
$$;
REVOKE ALL ON FUNCTION eagle_restore_account_event(uuid, varchar, text, uuid, timestamp, text) FROM PUBLIC;
