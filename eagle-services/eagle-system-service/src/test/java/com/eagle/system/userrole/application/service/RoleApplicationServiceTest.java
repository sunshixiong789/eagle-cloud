package com.eagle.system.userrole.application.service;

import com.eagle.system.userrole.domain.port.RoleWriteGuard;
import com.eagle.system.tenant.query.TenantMembershipQuery;
import com.eagle.common.tenant.TenantRuntime;
import java.util.Map;
import java.util.Set;
import org.springframework.test.util.ReflectionTestUtils;
import com.eagle.common.exception.AppException;
import com.eagle.common.exception.DomainException;
import com.eagle.common.exception.NotFoundException;
import com.eagle.system.userrole.application.command.CreateRoleCommand;
import com.eagle.system.userrole.application.command.UpdateRoleCommand;
import com.eagle.system.userrole.domain.model.Role;
import com.eagle.system.userrole.domain.model.enums.DataScope;
import com.eagle.system.userrole.domain.model.enums.SystemErrorCode;
import com.eagle.system.userrole.domain.repository.RoleRepository;
import com.eagle.system.userrole.domain.port.MemberUserReads;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RoleApplicationServiceTest {

    private static final Long ID = 10L;

    @Mock
    RoleRepository roleRepository;
    @Mock
    MemberUserReads reads;
    @Mock
    TenantMembershipQuery members;
    @Mock
    private RoleWriteGuard writes;

    @Mock
    private org.springframework.transaction.PlatformTransactionManager transactions;

    @InjectMocks
    RoleApplicationService service;

    private Role businessRole() {
        return Role.create("Manager", "manager", "manager role", 10);
    }

    private Role systemRole() {
        return Role.createSystemRole("Super", "super_admin", "system", 1, DataScope.ALL);
    }

    @Nested
    @DisplayName("createRole")
    class Create {
        @Test
        @DisplayName("仅角色编码唯一约束在提交时映射为冲突，其他约束与连接故障原样传递")
        void shouldMapOnlyRoleCodeViolationWhenCommitFails() {
            var command = new CreateRoleCommand("Manager", "manager", "desc", 10);
            var status = new org.springframework.transaction.support.SimpleTransactionStatus();
            when(transactions.getTransaction(any())).thenReturn(status);
            when(roleRepository.save(any(Role.class))).thenReturn(businessRole());
            var other = violation("uk_other", "23505");
            var outage = violation("uk_role_tenant_code", "08006");
            org.mockito.Mockito.doThrow(violation("uk_role_tenant_code", "23505"), other, outage)
                    .when(transactions).commit(status);
            var conflict = assertThrows(com.eagle.common.exception.ConflictException.class,
                    () -> service.createRole(command));
            assertEquals(SystemErrorCode.ROLE_CODE_EXISTS, conflict.getErrorCode());
            for (var failure : java.util.List.of(other, outage)) {
                org.junit.jupiter.api.Assertions.assertSame(failure,
                        assertThrows(RuntimeException.class, () -> service.createRole(command)));
            }
        }

        private RuntimeException violation(String name, String state) {
            return new RuntimeException(new org.hibernate.exception.ConstraintViolationException(
                    "insert", new java.sql.SQLException("test", state), name));
        }

        @Test
        @DisplayName("应创建")
        void shouldCreate() {
            CreateRoleCommand req = new CreateRoleCommand("Manager", "manager", "desc", 10);
            Role saved = businessRole();
            when(roleRepository.save(any(Role.class))).thenReturn(saved);

            Role response = service.createRole(req);

            assertEquals("manager", response.getRoleCode());
            verify(roleRepository).save(any(Role.class));
        }
    }

    @Nested
    @DisplayName("updateRole")
    class Update {
        @Test
        @DisplayName("应更新")
        void shouldUpdate() {
            Role role = businessRole();
            when(roleRepository.findById(ID)).thenReturn(Optional.of(role));
            when(roleRepository.save(role)).thenReturn(role);

            UpdateRoleCommand req = new UpdateRoleCommand("New Name", null, null);
            Role response = service.updateRole(ID, req);
            assertEquals("New Name", role.getRoleName());
            assertEquals("New Name", response.getRoleName());
        }

        @Test
        @DisplayName("角色被成员引用时返回冲突并保留角色")
        void shouldKeepRoleWhenAssigned() {
            when(roleRepository.findById(ID)).thenReturn(Optional.of(businessRole()));
            when(members.isRoleReferenced("0", ID)).thenReturn(true);
            var ex = assertThrows(com.eagle.common.exception.ConflictException.class, () -> service.deleteRole(ID));
            assertEquals(SystemErrorCode.ROLE_IN_USE, ex.getErrorCode());
            verify(roleRepository, never()).delete(any(Role.class));
        }

        @Test
        @DisplayName("应拒绝System角色")
        void shouldRejectSystemRole() {
            Role role = systemRole();
            when(roleRepository.findById(ID)).thenReturn(Optional.of(role));
            AppException ex = assertThrows(DomainException.class,
                    () -> service.updateRole(ID, new UpdateRoleCommand(null, null, null)));
            assertEquals(SystemErrorCode.ROLE_SYSTEM_PROTECTED, ex.getErrorCode());
            verify(roleRepository, never()).save(any());
        }

        @Test
        @DisplayName("缺失时应抛出")
        void shouldThrowWhenMissing() {
            when(roleRepository.findById(ID)).thenReturn(Optional.empty());
            AppException ex = assertThrows(NotFoundException.class,
                    () -> service.updateRole(ID, new UpdateRoleCommand(null, null, null)));
            assertEquals(SystemErrorCode.ROLE_NOT_FOUND, ex.getErrorCode());
        }
    }

    @Nested
    @DisplayName("deleteRole")
    class Delete {
        @Test
        @DisplayName("应删除")
        void shouldDelete() {
            Role role = businessRole();
            when(roleRepository.findById(ID)).thenReturn(Optional.of(role));
            service.deleteRole(ID);
            verify(roleRepository).delete(role);
        }

        @Test
        @DisplayName("应拒绝System角色")
        void shouldRejectSystemRole() {
            Role role = systemRole();
            when(roleRepository.findById(ID)).thenReturn(Optional.of(role));
            AppException ex = assertThrows(DomainException.class, () -> service.deleteRole(ID));
            assertEquals(SystemErrorCode.ROLE_SYSTEM_PROTECTED, ex.getErrorCode());
            verify(roleRepository, never()).delete(any(Role.class));
        }
    }

    @Nested
    @DisplayName("enable / disable")
    class EnableDisable {
        @Test
        @DisplayName("应启用")
        void shouldEnable() {
            Role role = businessRole();
            role.disable();
            when(roleRepository.findById(ID)).thenReturn(Optional.of(role));
            service.enableRole(ID);
            assertTrue(role.isActive());
        }

        @Test
        @DisplayName("应禁用")
        void shouldDisable() {
            Role role = businessRole();
            when(roleRepository.findById(ID)).thenReturn(Optional.of(role));
            service.disableRole(ID);
            assertFalse(role.isActive());
        }

        @Test
        @DisplayName("应拒绝System角色禁用")
        void shouldRejectSystemRoleDisable() {
            Role role = systemRole();
            when(roleRepository.findById(ID)).thenReturn(Optional.of(role));
            AppException ex = assertThrows(DomainException.class, () -> service.disableRole(ID));
            assertEquals(SystemErrorCode.ROLE_SYSTEM_PROTECTED, ex.getErrorCode());
        }
    }

    @ParameterizedTest
    @EnumSource(value = DataScope.class, names = {"DEPT", "DEPT_AND_CHILD"})
    @DisplayName("历史组织范围单独存在时无授权，混合 SELF 时只保留本人")
    void shouldIgnoreLegacyOrganizationScopeWhenNoOrganizationSourceExists(DataScope legacy) {
        String tenant = TenantRuntime.getDefaultTenantId();
        Role historical = businessRole();
        ReflectionTestUtils.setField(historical, "tenantId", tenant);
        ReflectionTestUtils.setField(historical, "dataScope", legacy);
        Role self = businessRole();
        ReflectionTestUtils.setField(self, "tenantId", tenant);
        Set<Long> actor = Set.of(1L);
        Set<Long> oldRoles = Set.of(11L);
        Set<Long> combined = Set.of(11L, 12L);
        when(members.findMemberRoleIdsByAccountIds(tenant, actor))
                .thenReturn(Map.of(1L, oldRoles)).thenReturn(Map.of(1L, combined));
        when(roleRepository.findAllById(oldRoles)).thenReturn(java.util.List.of(historical));
        when(roleRepository.findAllById(combined)).thenReturn(java.util.List.of(historical, self));

        var denied = service.resolveScope(tenant, 1L);
        assertFalse(denied.all());
        assertTrue(denied.owners().isEmpty());
        var limited = service.resolveScope(tenant, 1L);
        assertFalse(limited.all());
        assertEquals(actor, limited.owners());
    }

    @Test
    @DisplayName("仅合并本租户有效角色，对自定义名单再次过滤失效成员")
    void shouldFilterScopeWhenRolesOrOwnersBecomeInactive() {
        String tenant = TenantRuntime.getDefaultTenantId();
        Set<Long> ids = Set.of(11L, 12L, 13L, 14L);
        when(members.findMemberRoleIdsByAccountIds(tenant, Set.of(1L))).thenReturn(Map.of(1L, ids));
        Role self = businessRole();
        Role custom = businessRole();
        Role inactive = businessRole();
        Role foreign = systemRole();
        custom.configureScope(DataScope.CUSTOM, Set.of(2L, 3L));
        inactive.configureScope(DataScope.ALL, Set.of());
        inactive.disable();
        for (Role role : java.util.List.of(self, custom, inactive)) {
            ReflectionTestUtils.setField(role, "tenantId", tenant);
        }
        ReflectionTestUtils.setField(foreign, "tenantId", "other");
        when(roleRepository.findAllById(ids)).thenReturn(java.util.List.of(self, custom, inactive, foreign));
        when(members.findMemberRoleIdsByAccountIds(tenant, Set.of(1L, 2L, 3L)))
                .thenReturn(Map.of(1L, ids, 2L, Set.of()));
        var scope = service.resolveScope(tenant, 1L);
        org.assertj.core.api.Assertions.assertThat(scope.owners()).containsExactlyInAnyOrder(1L, 2L);
        assertFalse(scope.all());
        assertFalse(service.resolveScope("other", 1L).all());
        inactive.enable();
        assertTrue(service.resolveScope(tenant, 1L).all());
    }

    @Test
    @DisplayName("组织范围、空自定义名单及越权所有者均不可配置")
    void shouldRejectInvalidOwnersWhenConfiguringScope() {
        Role role = businessRole();
        for (DataScope scope : Set.of(DataScope.DEPT, DataScope.DEPT_AND_CHILD, DataScope.CUSTOM)) {
            assertThrows(DomainException.class, () -> role.configureScope(scope, Set.of()));
        }
        assertThrows(DomainException.class, () -> role.configureScope(DataScope.SELF, Set.of(1L)));
        assertThrows(DomainException.class, () -> role.configureScope(DataScope.CUSTOM, Set.of(-1L)));
        assertThrows(DomainException.class, () -> systemRole().configureScope(DataScope.SELF, Set.of()));
        when(roleRepository.findById(ID)).thenReturn(java.util.Optional.of(role));
        ReflectionTestUtils.setField(role, "tenantId", TenantRuntime.getDefaultTenantId());
        assertThrows(DomainException.class, () -> service.configureScope(ID, DataScope.CUSTOM, Set.of(999L)));
    }

    @Test
    @DisplayName("跨租户及超额名单在查询成员前拒绝，合法名单可写入并切回仅本人")
    void shouldValidateTenantAndSizeWhenReplacingCustomOwners() {
        Role role = businessRole();
        var tenant = TenantRuntime.getDefaultTenantId();
        ReflectionTestUtils.setField(role, "tenantId", tenant + "-other");
        when(roleRepository.findById(ID)).thenReturn(Optional.of(role));
        assertThrows(DomainException.class, () -> service.configureScope(ID, DataScope.CUSTOM, Set.of(1L)));
        ReflectionTestUtils.setField(role, "tenantId", tenant);
        var oversized = Set.copyOf(java.util.stream.LongStream.rangeClosed(1, 101).boxed().toList());
        assertThrows(DomainException.class, () -> service.configureScope(ID, DataScope.CUSTOM, oversized));
        verify(roleRepository, never()).save(any());
        org.mockito.Mockito.verifyNoInteractions(members);

        var owners = Set.of(1L, 2L);
        when(members.findMemberRoleIdsByAccountIds(tenant, owners)).thenReturn(Map.of(1L, Set.of(), 2L, Set.of()));
        service.configureScope(ID, DataScope.CUSTOM, owners);
        assertEquals(owners, role.customOwners());
        service.configureScope(ID, DataScope.SELF, Set.of());
        assertTrue(role.customOwners().isEmpty());
        verify(roleRepository, org.mockito.Mockito.times(2)).save(role);
    }
}
