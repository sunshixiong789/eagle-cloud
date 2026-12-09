-- 为既有的交互式 OAuth2 客户端幂等补充 tenant_switch 授权类型（排除纯 client_credentials 机器客户端）
UPDATE oauth2_client AS client
SET authorization_grant_types = CASE
        WHEN trim(both ',' from regexp_replace(client.authorization_grant_types, '[[:space:]]+', '', 'g')) = ''
            THEN 'tenant_switch'
        ELSE trim(both ',' from regexp_replace(client.authorization_grant_types, '[[:space:]]+', '', 'g')) || ',tenant_switch'
    END,
    version = client.version + 1
WHERE client.authorization_grant_types ~ '(^|,)[[:space:]]*(authorization_code|refresh_token|sms_code|wechat_app|wechat_mini_program|apple_app)[[:space:]]*(,|$)'
  AND NOT (client.authorization_grant_types ~ '(^|,)[[:space:]]*tenant_switch[[:space:]]*(,|$)');
