-- 故障处置仅限本服务的账号事件。保留操作者和原载荷摘要，不复制联系方式。
CREATE TABLE eagle_account_event_replay (
    operation_id uuid PRIMARY KEY,
    record_id varchar(255) NOT NULL,
    event_id varchar(128) NOT NULL,
    previous_status varchar(20) NOT NULL,
    previous_payload_sha256 varchar(64) NOT NULL,
    operator_name text NOT NULL,
    reason varchar(500) NOT NULL CHECK (btrim(reason) <> ''),
    requested_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE FUNCTION eagle_replay_account_event(request_id uuid, target_id varchar, expected_event varchar, reason_text text)
RETURNS boolean LANGUAGE plpgsql SECURITY INVOKER AS $$
DECLARE
    original outbox_record%ROWTYPE;
    body jsonb;
    account bigint;
    canonical_name text;
BEGIN
    IF request_id IS NULL OR expected_event IS NULL OR btrim(expected_event) = ''
       OR reason_text IS NULL OR btrim(reason_text) = '' THEN
        RETURN false;
    END IF;
    SELECT * INTO original FROM outbox_record WHERE id = target_id FOR UPDATE;
    IF NOT FOUND OR original.status NOT IN ('FAILED', 'COMPLETED')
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
        SELECT username INTO canonical_name FROM auth_account WHERE id = account;
        IF NOT FOUND OR canonical_name IS NULL OR btrim(canonical_name) = ''
           OR (coalesce(btrim(body->>'username'), '') <> '' AND body->>'username' <> canonical_name) THEN
            RETURN false;
        END IF;
        body := jsonb_set(body, '{username}', to_jsonb(canonical_name));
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
    UPDATE outbox_record SET payload = jsonb_set(body, '{accountId}', to_jsonb(account))::text,
        status = 'NEW', failure_count = 0, next_retry_at = CURRENT_TIMESTAMP,
        failure_reason = NULL, completed_at = NULL WHERE id = target_id;
    RETURN true;
END;
$$;

REVOKE ALL ON FUNCTION eagle_replay_account_event(uuid, varchar, varchar, text) FROM PUBLIC;
