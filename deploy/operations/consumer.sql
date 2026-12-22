-- 从已授权租户中按原始事件 ID 定位。可进一步限制到工单对应的租户。
SELECT event_id, tag, status, total_attempts, create_time, resolved_at, tenant_id, failure_kind, failure_id
FROM sys_operations_event WHERE event_id = :'event_id'
\if :{?tenant_id}
AND coalesce(tenant_id, '') = :'tenant_id'
\endif
ORDER BY tenant_id, tag, create_time, failure_id LIMIT 100;
