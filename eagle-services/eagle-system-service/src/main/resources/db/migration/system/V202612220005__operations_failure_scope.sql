-- 权限由独立运维角色和租户授权表共同限定。空串仅允许查看未携带租户的历史记录。
CREATE TABLE sys_operations_tenant_scope (
    reader name NOT NULL,
    tenant_id varchar(64) NOT NULL,
    PRIMARY KEY(reader, tenant_id)
);
REVOKE ALL ON sys_operations_tenant_scope FROM PUBLIC;

CREATE OR REPLACE VIEW sys_operations_event WITH (security_barrier=true) AS
SELECT e.* FROM (
    SELECT event_id, tag, status, total_attempts, create_time, resolved_at, tenant_id,
           NULL::varchar(32) AS failure_kind, id AS failure_id FROM sys_dead_letter
    UNION ALL
    SELECT event_id, 'user_message_send', 'FAILED', total_attempts, create_time, NULL, tenant_id,
           failure_kind, seq FROM user_message_failure
) e WHERE EXISTS (
    SELECT 1 FROM sys_operations_tenant_scope scope
    WHERE scope.reader=current_user AND scope.tenant_id=coalesce(e.tenant_id, '')
);
