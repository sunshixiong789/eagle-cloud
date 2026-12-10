package com.eagle.system.tenant.application.service;

import com.eagle.common.exception.ConflictException;
import com.eagle.common.exception.DomainException;
import com.eagle.system.tenant.application.command.AddTenantMemberCommand;
import com.eagle.system.tenant.application.command.UpdateTenantMemberRolesCommand;
import com.eagle.system.tenant.application.dto.TenantMemberView;
import com.eagle.system.tenant.domain.model.Tenant;
import com.eagle.system.tenant.domain.model.TenantMember;
import com.eagle.system.tenant.domain.model.enums.TenantErrorCode;
import com.eagle.system.tenant.domain.model.enums.TenantMemberStatus;
import com.eagle.system.tenant.domain.port.TenantRoleValidationPort;
import com.eagle.system.tenant.domain.repository.TenantMemberRepository;
import com.eagle.system.tenant.domain.repository.TenantRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("TenantMemberApplicationService 单元测试")
class TenantMemberApplicationServiceTest {

    @Mock
    private TenantRepository tenantRepository;

    @Mock
    private TenantMemberRepository tenantMemberRepository;

    @Mock
    private TenantRoleValidationPort roleValidationPort;

    private TenantMemberApplicationService service;

    @BeforeEach
    void setUp() {
        service = new TenantMemberApplicationService(
                tenantRepository, tenantMemberRepository, Optional.of(roleValidationPort));
    }

    @Test
    @DisplayName("addMember：达到 maxMembers 配额时应抛出 TENANT_MEMBER_LIMIT_EXCEEDED")
    void shouldRejectAddMemberWhenQuotaExceeded() {
        Tenant tenant = Tenant.create("t_acme", "Acme", null, null, null, null, 2, null);
        when(tenantRepository.findByTenantIdForUpdate("t_acme")).thenReturn(Optional.of(tenant));
        when(tenantMemberRepository.existsByTenantIdAndAccountId("t_acme", 99L)).thenReturn(false);
        when(tenantMemberRepository.countByTenantIdAndStatus("t_acme", TenantMemberStatus.ACTIVE)).thenReturn(2L);

        assertThatThrownBy(() -> service.addMember("t_acme", new AddTenantMemberCommand(99L, Set.of(1L), false)))
                .isInstanceOf(DomainException.class)
                .extracting(e -> ((DomainException) e).getErrorCode())
                .isEqualTo(TenantErrorCode.TENANT_MEMBER_LIMIT_EXCEEDED);

        verify(tenantMemberRepository, never()).save(any());
    }

    @Test
    @DisplayName("addMember：重复成员抛出 TENANT_MEMBER_ALREADY_EXISTS；合法角色通过端口校验")
    void shouldValidateDuplicateMemberAndRoleScopeOnAdd() {
        Tenant tenant = Tenant.create("t_acme", "Acme", null, null, null, null, 10, null);
        when(tenantRepository.findByTenantIdForUpdate("t_acme")).thenReturn(Optional.of(tenant));
        when(tenantMemberRepository.existsByTenantIdAndAccountId("t_acme", 50L)).thenReturn(true);

        assertThatThrownBy(() -> service.addMember("t_acme", new AddTenantMemberCommand(50L, Set.of(), false)))
                .isInstanceOf(ConflictException.class)
                .extracting(e -> ((ConflictException) e).getErrorCode())
                .isEqualTo(TenantErrorCode.TENANT_MEMBER_ALREADY_EXISTS);

        when(tenantMemberRepository.existsByTenantIdAndAccountId("t_acme", 51L)).thenReturn(false);
        when(tenantMemberRepository.countByTenantIdAndStatus("t_acme", TenantMemberStatus.ACTIVE)).thenReturn(1L);
        doThrow(TenantErrorCode.TENANT_ROLE_SCOPE_MISMATCH.toDomainException())
                .when(roleValidationPort).validateRolesForTenant("t_acme", Set.of(999L));

        assertThatThrownBy(() -> service.addMember("t_acme", new AddTenantMemberCommand(51L, Set.of(999L), false)))
                .isInstanceOf(DomainException.class)
                .extracting(e -> ((DomainException) e).getErrorCode())
                .isEqualTo(TenantErrorCode.TENANT_ROLE_SCOPE_MISMATCH);

        when(tenantMemberRepository.save(any(TenantMember.class))).thenAnswer(inv -> inv.getArgument(0));
        TenantMemberView added = service.addMember("t_acme", new AddTenantMemberCommand(52L, Set.of(10L), false));
        verify(roleValidationPort).validateRolesForTenant("t_acme", Set.of(10L));
        assertThat(added.accountId()).isEqualTo(52L);
        assertThat(added.roleIds()).containsExactly(10L);
    }

    @Test
    @DisplayName("updateMemberRoles / removeMember：禁止降级或移除最后一名活跃 Owner")
    void shouldProtectLastActiveOwnerOnDemoteAndRemove() {
        Tenant tenant = Tenant.create("t_acme", "Acme", null, null, null, null, null, null);
        TenantMember soleOwner = TenantMember.create("t_acme", 10L, true, Set.of(1L));

        when(tenantRepository.findByTenantIdForUpdate("t_acme")).thenReturn(Optional.of(tenant));
        when(tenantMemberRepository.findByTenantIdAndAccountIdWithRoles("t_acme", 10L))
                .thenReturn(Optional.of(soleOwner));
        when(tenantMemberRepository.findByTenantIdAndAccountId("t_acme", 10L))
                .thenReturn(Optional.of(soleOwner));
        when(tenantMemberRepository.countByTenantIdAndOwnerTrueAndStatus("t_acme", TenantMemberStatus.ACTIVE))
                .thenReturn(1L);

        assertThatThrownBy(() -> service.updateMemberRoles("t_acme", 10L,
                new UpdateTenantMemberRolesCommand(Set.of(1L), false)))
                .isInstanceOf(DomainException.class)
                .extracting(e -> ((DomainException) e).getErrorCode())
                .isEqualTo(TenantErrorCode.TENANT_LAST_OWNER_PROTECTED);

        assertThatThrownBy(() -> service.removeMember("t_acme", 10L))
                .isInstanceOf(DomainException.class)
                .extracting(e -> ((DomainException) e).getErrorCode())
                .isEqualTo(TenantErrorCode.TENANT_LAST_OWNER_PROTECTED);
        verify(tenantMemberRepository, never()).delete(any(TenantMember.class));

        // 若存在多名活跃 Owner，则允许降级/移出其中一名
        when(tenantMemberRepository.countByTenantIdAndOwnerTrueAndStatus("t_acme", TenantMemberStatus.ACTIVE))
                .thenReturn(2L);
        when(tenantMemberRepository.save(soleOwner)).thenReturn(soleOwner);
        TenantMemberView updated = service.updateMemberRoles("t_acme", 10L,
                new UpdateTenantMemberRolesCommand(Set.of(2L), false));
        verify(roleValidationPort).validateRolesForTenant("t_acme", Set.of(2L));
        assertThat(updated.owner()).isFalse();
        assertThat(updated.roleIds()).containsExactly(2L);

        TenantMember anotherOwner = TenantMember.create("t_acme", 11L, true, Set.of(1L));
        when(tenantMemberRepository.findByTenantIdAndAccountId("t_acme", 11L))
                .thenReturn(Optional.of(anotherOwner));
        service.removeMember("t_acme", 11L);
        verify(tenantMemberRepository).delete(anotherOwner);
    }
}
