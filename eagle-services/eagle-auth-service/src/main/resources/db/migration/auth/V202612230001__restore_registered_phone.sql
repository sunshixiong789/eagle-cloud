-- 恢复损坏的 AccountRegisteredEvent 时同步从 auth_account 回填权威手机号，防止下游 sys_user.phone 静默置空。
CREATE OR REPLACE FUNCTION eagle_replay_account_event(request_id uuid, target_id varchar, expected_event varchar, reason_text text)
RETURNS boolean LANGUAGE plpgsql SECURITY INVOKER AS $$
DECLARE
    original outbox_record%ROWTYPE;
    saved auth_retention_archive%ROWTYPE;
    body jsonb;
    account bigint;
    canonical_name text;
    canonical_phone text;
BEGIN
    IF request_id IS NULL OR expected_event IS NULL OR btrim(expected_event) = ''
       OR reason_text IS NULL OR btrim(reason_text) = '' THEN
        RETURN false;
    END IF;
    SELECT * INTO original FROM outbox_record WHERE id = target_id FOR UPDATE;
    IF NOT FOUND THEN
        SELECT * INTO saved FROM auth_retention_archive
            WHERE kind = 'completed' AND source_id = target_id FOR UPDATE;
        IF NOT FOUND OR saved.snapshot->>'id' IS DISTINCT FROM target_id
           OR saved.snapshot->>'status' IS DISTINCT FROM 'COMPLETED' THEN
            RETURN false;
        END IF;
        original := jsonb_populate_record(NULL::outbox_record, saved.snapshot);
    END IF;
    IF original.payload IS NOT JSON OR original.record_key IS NULL OR original.status NOT IN ('FAILED', 'COMPLETED')
       OR original.record_key !~ '^account-[1-9][0-9]*$' THEN
        RETURN false;
    END IF;
    body := original.payload::jsonb;
    account := substring(original.record_key FROM 9)::bigint;
    IF body #>> '{identity,eventId}' IS DISTINCT FROM expected_event
       OR coalesce(body->>'accountId', account::text) <> account::text THEN
        RETURN false;
    END IF;
    IF original.handler_id = 'auth.account.registered'
       AND original.record_type = 'com.eagle.auth.core.domain.event.AccountRegisteredEvent' THEN
        SELECT username, phone INTO canonical_name, canonical_phone FROM auth_account WHERE id = account;
        IF NOT FOUND OR canonical_name IS NULL OR btrim(canonical_name) = ''
           OR (coalesce(btrim(body->>'username'), '') <> '' AND body->>'username' <> canonical_name) THEN
            RETURN false;
        END IF;
        body := jsonb_set(body, '{username}', to_jsonb(canonical_name));
        IF coalesce(btrim(body->>'phone'), '') = '' AND canonical_phone IS NOT NULL AND btrim(canonical_phone) <> '' THEN
            body := jsonb_set(body, '{phone}', to_jsonb(canonical_phone));
        END IF;
    ELSIF original.handler_id = 'auth.account.deleted'
          AND original.record_type = 'com.eagle.auth.core.domain.event.AccountDeletedEvent' THEN
        IF EXISTS (SELECT 1 FROM auth_account WHERE id = account) THEN
            RETURN false;
        END IF;
    ELSE
        RETURN false;
    END IF;
    INSERT INTO eagle_account_event_replay
        (operation_id, record_id, event_id, previous_status, previous_payload_sha256, operator_name, reason)
    VALUES (request_id, target_id, expected_event, original.status,
            encode(sha256(convert_to(original.payload, 'UTF8')), 'hex'), session_user, reason_text)
    ON CONFLICT (operation_id) DO NOTHING;
    IF NOT FOUND THEN
        RETURN false;
    END IF;
    IF saved.source_id IS NOT NULL THEN
        INSERT INTO auth_replayed_snapshot(operation_id, source_id, request_id, archived_at, snapshot)
            VALUES (request_id, target_id, saved.request_id, saved.archived_at, saved.snapshot);
        INSERT INTO outbox_record SELECT (original).*;
        DELETE FROM auth_retention_archive WHERE kind = 'completed' AND source_id = target_id;
    END IF;
    UPDATE outbox_record SET payload = jsonb_set(body, '{accountId}', to_jsonb(account))::text,
        status = 'NEW', failure_count = 0, next_retry_at = CURRENT_TIMESTAMP,
        failure_reason = NULL, completed_at = NULL WHERE id = target_id;
    RETURN true;
END;
$$;

REVOKE ALL ON FUNCTION eagle_replay_account_event(uuid, varchar, varchar, text) FROM PUBLIC;
