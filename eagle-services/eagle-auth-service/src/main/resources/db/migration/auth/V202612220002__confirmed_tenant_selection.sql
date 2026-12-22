-- 只保存登录落点，不携带任何成员或角色权限。请求顺序先于远程授权与会话写入分配。
CREATE SEQUENCE auth_tenant_selection_order;
CREATE TABLE auth_tenant_selection (
    account_id bigint PRIMARY KEY,
    tenant_id varchar(64) NOT NULL,
    selection_order bigint NOT NULL,
    confirmed_at timestamptz NOT NULL DEFAULT clock_timestamp()
);

-- 令牌签发和会话登记完成后才调用，重复回调或迟到请求不会覆盖更新的选择。
CREATE FUNCTION auth_confirm_tenant(account bigint, tenant varchar, attempt bigint) RETURNS boolean
LANGUAGE sql SECURITY INVOKER AS $$
    WITH saved AS (
        INSERT INTO auth_tenant_selection(account_id, tenant_id, selection_order) VALUES (account, tenant, attempt)
        ON CONFLICT (account_id) DO UPDATE SET tenant_id=excluded.tenant_id,
            selection_order=excluded.selection_order, confirmed_at=clock_timestamp()
        WHERE auth_tenant_selection.selection_order < excluded.selection_order
        RETURNING account_id
    ) SELECT EXISTS (SELECT 1 FROM saved);
$$;
