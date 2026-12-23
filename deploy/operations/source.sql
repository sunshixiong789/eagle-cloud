-- 使用 Auth 的只读运维连接。event_id 为 psql 变量。
SELECT record_id, event_id, handler_id, status, failure_count, created_at, next_retry_at, completed_at, archived
FROM auth_operations_event WHERE event_id = :'event_id' ORDER BY created_at, record_id LIMIT 100;
