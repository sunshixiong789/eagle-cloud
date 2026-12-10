package com.eagle.system.userrole.infrastructure.adapter;

import com.eagle.common.exception.DomainException;
import com.eagle.common.exception.ForbiddenException;
import com.eagle.common.tenant.TenantContextErrorCode;
import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.common.tenant.TenantProperties;
import com.eagle.common.tenant.TenantRuntime;
import com.eagle.datajpa.tenant.JpaTenantScope;
import com.eagle.system.userrole.domain.model.Role;
import com.eagle.system.userrole.domain.model.enums.DataScope;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("TenantRoleProvisioningAdapter 单元测试")
class TenantRoleProvisioningAdapterTest {

    @Mock
    private RoleRepository roleRepository;

    private TenantRoleProvisioningAdapter adapter;

    @BeforeEach
    void setUp() {
        adapter = new TenantRoleProvisioningAdapter(roleRepository);
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
        TenantRuntime.reset();
    }

    @Test
    @DisplayName("在目标租户上下文内仅预置 admin 与 user 角色，绝不创建 super_admin，并返回 adminRoleId")
    void shouldProvisionOnlyAdminAndUserRolesAndReturnAdminRoleId() {
        TenantProperties props = new TenantProperties();
        props.setEnabled(true);
        TenantRuntime.configureForTest(props);

        when(roleRepository.findByRoleCode("admin")).thenReturn(Optional.empty());
        when(roleRepository.findByRoleCode("user")).thenReturn(Optional.empty());
        when(roleRepository.save(any(Role.class))).thenAnswer(invocation -> {
            Role role = invocation.getArgument(0);
            ReflectionTestUtils.setField(role, "id", "admin".equals(role.getRoleCode()) ? 101L : 102L);
            return role;
        });

        Long adminRoleId = TenantContextHolder.runAsTenant("t_acme",
                () -> adapter.provisionDefaultRolesAndGetAdminRoleId("t_acme"));

        assertThat(adminRoleId).isEqualTo(101L);
        ArgumentCaptor<Role> captor = ArgumentCaptor.forClass(Role.class);
        verify(roleRepository, times(2)).save(captor.capture());
        assertThat(captor.getAllValues())
                .extracting(Role::getRoleCode)
                .containsExactlyInAnyOrder("admin", "user")
                .doesNotContain("super_admin");
    }

    @Test
    @DisplayName("角色已存在时幂等复用已有 admin 角色 ID 不重复插入")
    void shouldReuseExistingRolesIdempotently() {
        Role existingAdmin = Role.createSystemRole("租户管理员", "admin", null, 1, DataScope.ALL);
        ReflectionTestUtils.setField(existingAdmin, "id", 201L);
        Role existingUser = Role.createSystemRole("普通用户", "user", null, 2, DataScope.SELF);
        ReflectionTestUtils.setField(existingUser, "id", 202L);
        when(roleRepository.findByRoleCode("admin")).thenReturn(Optional.of(existingAdmin));
        when(roleRepository.findByRoleCode("user")).thenReturn(Optional.of(existingUser));

        Long adminRoleId = JpaTenantScope.call("t_beta",
                () -> adapter.provisionDefaultRolesAndGetAdminRoleId("t_beta"));

        assertThat(adminRoleId).isEqualTo(201L);
        verify(roleRepository, never()).save(any());
    }

    @Test
    @DisplayName("多租户开启但当前上下文未切换至目标租户时拒绝预置，防止串租户写库")
    void shouldRejectWhenTenantContextMismatched() {
        TenantProperties props = new TenantProperties();
        props.setEnabled(true);
        TenantRuntime.configureForTest(props);

        assertThatThrownBy(() -> TenantContextHolder.runAsTenant("0",
                () -> adapter.provisionDefaultRolesAndGetAdminRoleId("t_acme")))
                .isInstanceOf(ForbiddenException.class)
                .extracting(e -> ((ForbiddenException) e).getErrorCode())
                .isEqualTo(TenantContextErrorCode.TENANT_CONTEXT_MISSING);
        verify(roleRepository, never()).save(any());
    }

    @Test
    @DisplayName("拒绝默认租户及未分配 ID 的异常 admin 角色")
    void shouldRejectDefaultTenantAndNullAdminRoleId() {
        assertThatThrownBy(() -> adapter.provisionDefaultRolesAndGetAdminRoleId("0"))
                .isInstanceOf(DomainException.class);

        Role adminWithoutId = Role.createSystemRole("租户管理员", "admin", null, 1, DataScope.ALL);
        Role userRole = Role.createSystemRole("普通用户", "user", null, 2, DataScope.SELF);
        when(roleRepository.findByRoleCode("admin")).thenReturn(Optional.of(adminWithoutId));
        when(roleRepository.findByRoleCode("user")).thenReturn(Optional.of(userRole));

        assertThatThrownBy(() -> JpaTenantScope.call("t_broken",
                () -> adapter.provisionDefaultRolesAndGetAdminRoleId("t_broken")))
                .isInstanceOf(IllegalStateException.class);
    }
}
