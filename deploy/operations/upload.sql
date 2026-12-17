-- 仅在 System 库执行，已发布、租户不符、租约仍有效或未耗尽的请求返回 false。
SELECT sys_retry_upload(:'operation_id'::uuid, :'tenant_id', :'file_id'::bigint, :'ticket') AS accepted;
