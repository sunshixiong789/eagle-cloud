-- 同一授权刷新后指向最新访问令牌。旧数据只从 SAS 已签名的令牌元数据恢复标识。
ALTER TABLE oauth2_authorization ADD COLUMN eagle_access_jti varchar(128);
UPDATE oauth2_authorization
SET eagle_access_jti = jsonb_path_query_first(access_token_metadata::jsonb, '$.**.jti') #>> '{}'
WHERE refresh_token_value IS NOT NULL AND access_token_metadata IS JSON;
CREATE INDEX idx_authorization_access_jti ON oauth2_authorization (eagle_access_jti)
    WHERE eagle_access_jti IS NOT NULL;
