package com.eagle.system.userrole.infrastructure.event;

import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.common.tenant.TenantRuntime;
import com.eagle.system.tenant.domain.event.TenantCreatedEvent;
import com.eagle.system.tenant.query.TenantMembershipQuery;
import com.eagle.system.userrole.domain.model.Role;
import com.eagle.system.userrole.domain.repository.RoleRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("TenantRoleProvisioningListener 单元测试")
class TenantRoleProvisioningListenerTest {

    @Mock
    private RoleRepository roleRepository;

    @Mock
    private TenantMembershipQuery tenantMembershipQuery;

    private TenantRoleProvisioningListener listener;

    @BeforeEach
    void setUp() {
        listener = new TenantRoleProvisioningListener(
                roleRepository, tenantMembershipQuery, Optional.empty());
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
        TenantRuntime.reset();
    }

    @Test
    @DisplayName("新租户创建时仅预置 admin 与 user 角色，绝不创建 super_admin，并为所有者分配 admin")
    void shouldProvisionOnlyAdminAndUserRolesAndAssignOwner() {
        when(roleRepository.findByRoleCode("admin")).thenReturn(Optional.empty());
        when(roleRepository.findByRoleCode("user")).thenReturn(Optional.empty());
        when(roleRepository.save(any(Role.class))).thenAnswer(invocation -> {
            Role role = invocation.getArgument(0);
            ReflectionTestUtils.setField(role, "id", "admin".equals(role.getRoleCode()) ? 101L : 102L);
            // 验证预置角色期间处于目标租户上下文
            assertThat(TenantContextHolder.getTenantId()).isEqualTo("t_acme");
            return role;
        });

        listener.onTenantCreated(new TenantCreatedEvent("t_acme", 42L));

        ArgumentCaptor<Role> captor = ArgumentCaptor.forClass(Role.class);
        verify(roleRepository, times(2)).save(captor.capture());
        assertThat(captor.getAllValues())
                .extracting(Role::getRoleCode)
                .containsExactlyInAnyOrder("admin", "user")
                .doesNotContain("super_admin");
        verify(tenantMembershipQuery).assignMemberRoles("t_acme", 42L, Set.of(101L));
        assertThat(TenantContextHolder.getTenantId()).isNull();
    }

    @Test
    @DisplayName("无初始所有者时不触发成员角色绑定，且忽略默认租户事件")
    void shouldSkipOwnerAssignmentWhenNullAndIgnoreDefaultTenant() {
        listener.onTenantCreated(new TenantCreatedEvent("0", 1L));
        verify(roleRepository, never()).findByRoleCode(any());
        verify(tenantMembershipQuery, never()).assignMemberRoles(any(), any(), any());

        Role existingAdmin = Role.createSystemRole("租户管理员", "admin", null, 1,
                com.eagle.system.userrole.domain.model.enums.DataScope.ALL);
        ReflectionTestUtils.setField(existingAdmin, "id", 201L);
        Role existingUser = Role.createSystemRole("普通用户", "user", null, 2,
                com.eagle.system.userrole.domain.model.enums.DataScope.SELF);
        when(roleRepository.findByRoleCode("admin")).thenReturn(Optional.of(existingAdmin));
        when(roleRepository.findByRoleCode("user")).thenReturn(Optional.of(existingUser));

        listener.onTenantCreated(new TenantCreatedEvent("t_beta", null));
        verify(roleRepository, never()).save(any());
        verify(tenantMembershipQuery, never()).assignMemberRoles(any(), any(), any());
    }
}
