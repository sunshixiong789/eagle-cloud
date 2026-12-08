package com.eagle.system.userrole.infrastructure.adapter;

import com.eagle.common.tenant.TenantIdValidator;
import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.common.tenant.TenantRuntime;
import com.eagle.system.tenant.domain.port.TenantRoleValidationPort;
import com.eagle.system.userrole.domain.model.Role;
import com.eagle.system.userrole.domain.model.enums.SystemErrorCode;
import com.eagle.system.userrole.domain.repository.RoleRepository;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * {@link TenantRoleValidationPort} 的 {@code userrole} 模块适配器实现。
 *
 * <p>在目标租户上下文与独立只读事务中加载角色列表，确保 Hibernate {@code @TenantId}
 * 过滤严格作用于目标租户，并禁止在非默认租户分配平台级 {@code super_admin} 角色。
 */
@Component
public class TenantRoleValidationAdapter implements TenantRoleValidationPort {

    private static final String SUPER_ADMIN_ROLE_CODE = "super_admin";

    private final RoleRepository roleRepository;
    private final @Nullable PlatformTransactionManager transactionManager;

    @Autowired
    public TenantRoleValidationAdapter(
            RoleRepository roleRepository,
            Optional<PlatformTransactionManager> transactionManager) {
        this.roleRepository = roleRepository;
        this.transactionManager = transactionManager != null ? transactionManager.orElse(null) : null;
    }

    @Override
    public void validateRolesForTenant(String tenantId, Set<Long> roleIds) {
        if (roleIds == null || roleIds.isEmpty()) {
            return;
        }
        String validTenantId = TenantIdValidator.validate(tenantId);
        List<Role> roles = TenantContextHolder.runAsTenant(validTenantId, () -> loadRolesInNewReadOnlyTx(roleIds));
        if (roles.size() != roleIds.size()) {
            throw SystemErrorCode.ROLE_NOT_FOUND.toDomainException();
        }
        boolean isDefaultTenant = TenantRuntime.getDefaultTenantId().equals(validTenantId);
        for (Role role : roles) {
            if (!role.isActive()) {
                throw SystemErrorCode.ROLE_NOT_FOUND.toDomainException();
            }
            if (!isDefaultTenant && SUPER_ADMIN_ROLE_CODE.equals(role.getRoleCode())) {
                throw SystemErrorCode.ROLE_SYSTEM_PROTECTED.toDomainException();
            }
        }
    }

    private List<Role> loadRolesInNewReadOnlyTx(Set<Long> roleIds) {
        if (transactionManager == null) {
            return roleRepository.findAllById(roleIds);
        }
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        tx.setReadOnly(true);
        List<Role> result = tx.execute(status -> roleRepository.findAllById(roleIds));
        return result != null ? result : List.of();
    }
}
