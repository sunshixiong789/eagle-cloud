-- 使用 System 的只读运维连接，禁止显示原始载荷、异常和用户数据。
SELECT event_id, tag, status, total_attempts, create_time, resolved_at
FROM sys_operations_event WHERE event_id = :'event_id' ORDER BY create_time LIMIT 100;
