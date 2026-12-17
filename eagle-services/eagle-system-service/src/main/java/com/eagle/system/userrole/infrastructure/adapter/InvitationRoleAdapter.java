package com.eagle.system.userrole.infrastructure.adapter;

import com.eagle.system.tenant.domain.port.InvitationRolePort;
import com.eagle.common.exception.codes.CommonErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class InvitationRoleAdapter implements InvitationRolePort {
    private final JdbcClient jdbc;

    @Override
    public void requireOrdinaryRole(String tenantId, Long roleId) {
        if (jdbc.sql("""
                SELECT id FROM sys_role WHERE tenant_id = :tenant AND id = :role
                AND role_code = 'user' AND role_type = 'SYSTEM' AND status = 'NORMAL'
                AND data_scope = 'SELF' FOR SHARE
                """).param("tenant", tenantId).param("role", roleId).query(Long.class).optional().isEmpty()) {
            throw CommonErrorCode.INVALID_PARAMETER.toDomainException();
        }
    }
}
