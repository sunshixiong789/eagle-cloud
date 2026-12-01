ALTER TABLE auth_account ADD COLUMN bootstrap_admin boolean NOT NULL DEFAULT false;

-- 仅清理已经下线的 grant，保留其他客户端配置及历史授权会话。
UPDATE oauth2_client AS client
SET (authorization_grant_types, enabled) = (
    SELECT coalesce(string_agg(grant_type, ',' ORDER BY ordinal), ''),
           client.enabled AND count(*) > 0
    FROM regexp_split_to_table(
        regexp_replace(client.authorization_grant_types, '^[[:space:]]+|[[:space:]]+$', '', 'g'),
        '[[:space:]]*,[[:space:]]*'
    ) WITH ORDINALITY AS grants(grant_type, ordinal)
    WHERE grant_type NOT IN ('', 'phone_one_click', 'social_bind')
),
    version = client.version + 1
WHERE client.authorization_grant_types ~ '(^|,)[[:space:]]*(phone_one_click|social_bind)[[:space:]]*(,|$)';
