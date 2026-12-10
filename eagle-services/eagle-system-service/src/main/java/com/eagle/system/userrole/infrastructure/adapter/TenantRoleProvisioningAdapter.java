package com.eagle.system.userrole.infrastructure.adapter;

import com.eagle.common.exception.codes.CommonErrorCode;
import com.eagle.common.tenant.TenantContextErrorCode;
import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.common.tenant.TenantIdValidator;
import com.eagle.common.tenant.TenantRuntime;
import com.eagle.datajpa.tenant.JpaTenantScope;
import com.eagle.system.tenant.domain.port.TenantRoleProvisioningPort;
import com.eagle.system.userrole.domain.model.Role;
import com.eagle.system.userrole.domain.model.enums.DataScope;
import com.eagle.system.userrole.domain.repository.RoleRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * {@link TenantRoleProvisioningPort} 的 {@code userrole} 模块适配器实现。
 *
 * <p>参与租户创建的当前数据库事务，在已绑定至新建租户的上下文中幂等预置租户级 {@code admin} 与 {@code user}
 * 两个系统角色（绝不创建平台级 {@code super_admin}），确保租户、默认角色与初始 Owner 权限原子提交或整体回滚。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TenantRoleProvisioningAdapter implements TenantRoleProvisioningPort {

    private static final String ADMIN_ROLE_CODE = "admin";
    private static final String USER_ROLE_CODE = "user";

    private final RoleRepository roleRepository;

    @Override
    public Long provisionDefaultRolesAndGetAdminRoleId(String tenantId) {
        String validTenantId = TenantIdValidator.validate(tenantId);
        if (TenantRuntime.getDefaultTenantId().equals(validTenantId)) {
            throw CommonErrorCode.INVALID_PARAMETER.toDomainException();
        }
        String persistenceTenant = TenantRuntime.isEnabled() ? TenantContextHolder.getTenantId()
                : JpaTenantScope.singleTenantIdentifier();
        if (TenantContextHolder.isIgnoreTenant() || !validTenantId.equals(persistenceTenant)) {
            throw TenantContextErrorCode.TENANT_CONTEXT_MISSING.toForbiddenException();
        }

        Role adminRole = seedRole(validTenantId, ADMIN_ROLE_CODE, "租户管理员",
                "拥有当前租户所有管理权限", 1, DataScope.ALL);
        seedRole(validTenantId, USER_ROLE_CODE, "普通用户",
                "拥有基础查看权限", 2, DataScope.SELF);

        Long adminRoleId = adminRole.getId();
        if (adminRoleId == null) {
            throw new IllegalStateException("租户默认 admin 角色缺少有效 ID: tenantId=" + validTenantId);
        }
        return adminRoleId;
    }

    private Role seedRole(String tenantId, String roleCode, String roleName, String roleDesc,
                          Integer sortOrder, DataScope dataScope) {
        return roleRepository.findByRoleCode(roleCode).orElseGet(() -> {
            Role role = Role.createSystemRole(roleName, roleCode, roleDesc, sortOrder, dataScope);
            Role saved = roleRepository.save(role);
            log.info("租户默认角色预置成功: tenantId={}, roleCode={}", tenantId, roleCode);
            return saved;
        });
    }
}
