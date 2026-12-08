-- 清理 CREATE_ONLY 和手工登记的客户端，保留其余授权类型及原有授权会话。
UPDATE oauth2_client AS client
SET (authorization_grant_types, enabled) = (
    SELECT coalesce(string_agg(grant_type, ',' ORDER BY ordinal), ''),
           client.enabled AND count(*) > 0
    FROM regexp_split_to_table(
        regexp_replace(client.authorization_grant_types, '^[[:space:]]+|[[:space:]]+$', '', 'g'),
        '[[:space:]]*,[[:space:]]*'
    ) WITH ORDINALITY AS grants(grant_type, ordinal)
    WHERE grant_type NOT IN ('', 'taobao_app')
),
    version = client.version + 1
WHERE client.authorization_grant_types ~ '(^|,)[[:space:]]*taobao_app[[:space:]]*(,|$)';
