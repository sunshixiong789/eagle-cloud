package com.eagle.system.userrole.infrastructure.adapter;

import com.eagle.common.tenant.TenantIdValidator;
import com.eagle.common.tenant.TenantRuntime;
import com.eagle.system.tenant.domain.port.TenantRoleValidationPort;
import com.eagle.system.userrole.domain.model.enums.SystemErrorCode;
import com.eagle.system.userrole.domain.repository.RoleRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Set;

/** 只读取显式目标租户的标量，复用成员写事务，不切换 Hibernate 会话或借第二条连接。 */
@Component
@RequiredArgsConstructor
public class TenantRoleValidationAdapter implements TenantRoleValidationPort {

    private final RoleRepository roleRepository;

    @Override
    @Transactional
    public void validateRolesForTenant(String tenantId, Set<Long> roleIds) {
        if (roleIds.isEmpty()) {
            return;
        }
        String target = TenantIdValidator.validate(tenantId);
        List<String> codes = roleRepository.lockActiveCodes(target, roleIds);
        if (codes.size() != roleIds.size()) {
            throw SystemErrorCode.ROLE_NOT_FOUND.toDomainException();
        }
        if (!TenantRuntime.getDefaultTenantId().equals(target) && codes.contains("super_admin")) {
            throw SystemErrorCode.ROLE_SYSTEM_PROTECTED.toDomainException();
        }
    }
}
