package com.eagle.system.userrole.infrastructure.adapter;

import com.eagle.common.exception.DomainException;
import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.common.tenant.TenantRuntime;
import com.eagle.system.userrole.domain.model.Role;
import com.eagle.system.userrole.domain.model.enums.DataScope;
import com.eagle.system.userrole.domain.model.enums.SystemErrorCode;
import com.eagle.system.userrole.domain.repository.RoleRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("TenantRoleValidationAdapter 单元测试")
class TenantRoleValidationAdapterTest {

    @Mock
    private RoleRepository roleRepository;

    private TenantRoleValidationAdapter adapter;

    @BeforeEach
    void setUp() {
        adapter = new TenantRoleValidationAdapter(roleRepository, Optional.empty());
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
        TenantRuntime.reset();
    }

    @Test
    @DisplayName("非默认租户禁止分配 super_admin 系统角色")
    void shouldRejectSuperAdminInNonDefaultTenant() {
        Role superAdmin = Role.createSystemRole("超级管理员", "super_admin", null, 0, DataScope.ALL);
        when(roleRepository.findAllById(Set.of(1L))).thenAnswer(invocation -> {
            assertThat(TenantContextHolder.getTenantId()).isEqualTo("t_acme");
            return List.of(superAdmin);
        });

        assertThatThrownBy(() -> adapter.validateRolesForTenant("t_acme", Set.of(1L)))
                .isInstanceOf(DomainException.class)
                .extracting(ex -> ((DomainException) ex).getErrorCode())
                .isEqualTo(SystemErrorCode.ROLE_SYSTEM_PROTECTED);
    }

    @Test
    @DisplayName("默认租户允许分配启用的 super_admin 角色")
    void shouldAllowSuperAdminInDefaultTenant() {
        Role superAdmin = Role.createSystemRole("超级管理员", "super_admin", null, 0, DataScope.ALL);
        when(roleRepository.findAllById(Set.of(1L))).thenReturn(List.of(superAdmin));

        assertThatCode(() -> adapter.validateRolesForTenant("0", Set.of(1L)))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("跨租户或不存在/已禁用的角色 ID 应抛出 ROLE_NOT_FOUND")
    void shouldRejectMissingOrDisabledRolesInTenant() {
        when(roleRepository.findAllById(Set.of(99L))).thenReturn(List.of());

        assertThatThrownBy(() -> adapter.validateRolesForTenant("t_acme", Set.of(99L)))
                .isInstanceOf(DomainException.class)
                .extracting(ex -> ((DomainException) ex).getErrorCode())
                .isEqualTo(SystemErrorCode.ROLE_NOT_FOUND);

        Role disabled = Role.create("Ops", "ops", null, 3);
        disabled.disable();
        when(roleRepository.findAllById(Set.of(2L))).thenReturn(List.of(disabled));

        assertThatThrownBy(() -> adapter.validateRolesForTenant("t_acme", Set.of(2L)))
                .isInstanceOf(DomainException.class)
                .extracting(ex -> ((DomainException) ex).getErrorCode())
                .isEqualTo(SystemErrorCode.ROLE_NOT_FOUND);
    }
}
