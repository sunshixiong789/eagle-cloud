package com.eagle.system.userrole.infrastructure.event;

import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.common.tenant.TenantRuntime;
import com.eagle.system.tenant.domain.event.TenantCreatedEvent;
import com.eagle.system.tenant.query.TenantMembershipQuery;
import com.eagle.system.userrole.domain.model.Role;
import com.eagle.system.userrole.domain.model.enums.DataScope;
import com.eagle.system.userrole.domain.repository.RoleRepository;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Optional;
import java.util.Set;

/**
 * 租户创建事件监听器：为新创建的业务租户预置隔离的默认角色并初始化所有者权限。
 *
 * <p>仅创建租户级 {@code admin} 与 {@code user} 两个系统角色，绝不创建平台级 {@code super_admin}。
 */
@Slf4j
@Component
public class TenantRoleProvisioningListener {

    private static final String ADMIN_ROLE_CODE = "admin";
    private static final String USER_ROLE_CODE = "user";

    private final RoleRepository roleRepository;
    private final TenantMembershipQuery tenantMembershipQuery;
    private final @Nullable PlatformTransactionManager transactionManager;

    @Autowired
    public TenantRoleProvisioningListener(
            RoleRepository roleRepository,
            TenantMembershipQuery tenantMembershipQuery,
            Optional<PlatformTransactionManager> transactionManager) {
        this.roleRepository = roleRepository;
        this.tenantMembershipQuery = tenantMembershipQuery;
        this.transactionManager = transactionManager != null ? transactionManager.orElse(null) : null;
    }

    /**
     * 在租户创建事务提交后，于新租户上下文内预置默认角色，并为初始所有者绑定 {@code admin} 角色。
     *
     * @param event 租户创建成功领域事件
     */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onTenantCreated(TenantCreatedEvent event) {
        String createdTenantId = event.getCreatedTenantId();
        if (createdTenantId == null || createdTenantId.isBlank()
                || TenantRuntime.getDefaultTenantId().equals(createdTenantId)) {
            return;
        }
        Long adminRoleId = TenantContextHolder.runAsTenant(createdTenantId, () -> seedTenantRolesInNewTx());
        Long ownerAccountId = event.getOwnerAccountId();
        if (ownerAccountId != null && adminRoleId != null) {
            tenantMembershipQuery.assignMemberRoles(createdTenantId, ownerAccountId, Set.of(adminRoleId));
            log.info("已为新租户所有者绑定 admin 角色: tenantId={}, ownerAccountId={}, roleId={}",
                    createdTenantId, ownerAccountId, adminRoleId);
        }
    }

    private @Nullable Long seedTenantRolesInNewTx() {
        if (transactionManager == null) {
            return seedTenantRoles();
        }
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return tx.execute(status -> seedTenantRoles());
    }

    private @Nullable Long seedTenantRoles() {
        Role adminRole = seedRole(ADMIN_ROLE_CODE, "租户管理员",
                "拥有当前租户所有管理权限", 1, DataScope.ALL);
        seedRole(USER_ROLE_CODE, "普通用户",
                "拥有基础查看权限", 2, DataScope.SELF);
        return adminRole.getId();
    }

    private Role seedRole(String roleCode, String roleName, String roleDesc,
                          Integer sortOrder, DataScope dataScope) {
        return roleRepository.findByRoleCode(roleCode).orElseGet(() -> {
            Role role = Role.createSystemRole(roleName, roleCode, roleDesc, sortOrder, dataScope);
            Role saved = roleRepository.save(role);
            log.info("租户默认角色预置成功: tenantId={}, roleCode={}", TenantContextHolder.getTenantId(), roleCode);
            return saved;
        });
    }
}
