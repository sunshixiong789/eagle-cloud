-- 按原白名单扩展，授权名单只保存摘要，邀请凭据永不进入审计。
CREATE OR REPLACE FUNCTION sys_change_fields(item jsonb) RETURNS jsonb LANGUAGE sql IMMUTABLE STRICT AS $$
    SELECT coalesce(jsonb_object_agg(key, value), '{}'::jsonb)
        || CASE WHEN item->>'custom_accounts' IS NULL THEN '{}'::jsonb
                ELSE jsonb_build_object('custom_accounts_sha256',
                       encode(sha256(convert_to(item->>'custom_accounts','UTF8')), 'hex')) END
    FROM jsonb_each(item) WHERE key IN ('status','owner','role_id','account_id','role_code','member_id',
        'tenant_id','user_id','data_scope','max_members','closure_due_at','expire_time','expires_at','revoked','accepted_by');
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
    ELSIF TG_TABLE_NAME = 'sys_role' AND TG_OP = 'UPDATE' AND
          (before_data->>'data_scope' IS DISTINCT FROM after_data->>'data_scope'
           OR before_data->>'custom_accounts' IS DISTINCT FROM after_data->>'custom_accounts') THEN
        intent := 'CHANGE_ROLE_SCOPE';
    ELSIF TG_TABLE_NAME = 'sys_tenant_invitation' THEN
        intent := CASE
            WHEN TG_OP = 'INSERT' THEN 'ISSUE_INVITATION'
            WHEN TG_OP = 'UPDATE' AND before_data->>'accepted_by' IS DISTINCT FROM after_data->>'accepted_by'
                AND after_data->>'accepted_by' IS NOT NULL THEN 'ACCEPT_INVITATION'
            WHEN TG_OP = 'UPDATE' AND before_data->>'revoked' = 'false' AND after_data->>'revoked' = 'true'
                THEN 'REVOKE_INVITATION'
            ELSE TG_OP END;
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
