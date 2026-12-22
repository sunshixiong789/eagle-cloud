package com.eagle.system.tenant.application.support;

import com.eagle.common.exception.NotFoundException;
import com.eagle.common.tenant.TenantProperties;
import com.eagle.common.tenant.TenantRuntime;
import com.eagle.system.tenant.domain.model.Tenant;
import com.eagle.system.tenant.domain.model.TenantMember;
import com.eagle.system.tenant.domain.model.enums.TenantErrorCode;
import com.eagle.system.tenant.domain.model.enums.TenantMemberStatus;
import com.eagle.system.tenant.domain.port.TenantAccountLifecyclePort;
import com.eagle.system.tenant.domain.port.TenantRoleValidationPort;
import com.eagle.system.tenant.domain.repository.TenantMemberRepository;
import com.eagle.system.tenant.domain.repository.TenantRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("TenantMembershipCommandImpl 单元测试（跨模块写协同）")
class TenantMembershipCommandImplTest {

    @Mock
    private TenantAccountLifecyclePort accountLifecycle;

    @Mock
    private TenantRepository tenantRepository;

    @Mock
    private TenantMemberRepository tenantMemberRepository;

    @Mock
    private TenantRoleValidationPort roleValidationPort;

    private TenantMembershipCommandImpl command;

    @BeforeEach
    void setUp() {
        command = new TenantMembershipCommandImpl(
                tenantRepository,
                tenantMemberRepository,
                roleValidationPort, accountLifecycle);
    }

    @AfterEach
    void tearDown() {
        TenantRuntime.reset();
    }

    @Test
    @DisplayName("已注销账号既不能同步默认成员，也不能通过单租户角色分配补建成员")
    void shouldRejectDefaultMembershipWhenAccountDeleted() {
        doThrow(NotFoundException.class).when(accountLifecycle).lockForMembership(42L);

        assertThatThrownBy(() -> command.syncDefaultTenantMembership(42L, Set.of(), true))
                .isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> command.assignMemberRoles("0", 42L, Set.of()))
                .isInstanceOf(NotFoundException.class);
        verifyNoInteractions(tenantRepository, tenantMemberRepository);
    }

    @Test
    @DisplayName("ensureDefaultTenantExists 幂等初始化默认租户")
    void shouldEnsureDefaultTenantExistsIdempotently() {
        TenantProperties props = new TenantProperties();
        props.setDefaultTenantId("0");
        TenantRuntime.configureForTest(props);

        when(tenantRepository.existsByTenantId("0")).thenReturn(false).thenReturn(true);
        command.ensureDefaultTenantExists();
        command.ensureDefaultTenantExists();

        verify(tenantRepository).insertDefaultIfAbsent("0");
    }

    @Test
    @DisplayName("syncDefaultTenantMembership 支持新建与更新并保留已有 Owner")
    void shouldSyncDefaultTenantMembership() {
        when(tenantRepository.findByTenantIdForUpdate("0")).thenReturn(Optional.of(Tenant.createDefault("0", "默认租户")));
        when(tenantMemberRepository.findByTenantIdAndAccountIdWithRoles("0", 42L))
                .thenReturn(Optional.empty());

        command.syncDefaultTenantMembership(42L, Set.of(1L, 2L), true);

        ArgumentCaptor<TenantMember> createdCaptor = ArgumentCaptor.forClass(TenantMember.class);
        verify(tenantMemberRepository).save(createdCaptor.capture());
        assertThat(createdCaptor.getValue().isOwner()).isTrue();
        assertThat(createdCaptor.getValue().getRoleIds()).containsExactlyInAnyOrder(1L, 2L);

        TenantMember existing = TenantMember.create("0", 42L, true, Set.of(1L));
        when(tenantMemberRepository.findByTenantIdAndAccountIdWithRoles("0", 42L))
                .thenReturn(Optional.of(existing));
        command.syncDefaultTenantMembership(42L, Set.of(3L), false);

        assertThat(existing.isOwner()).isTrue();
        assertThat(existing.getRoleIds()).containsExactly(3L);
    }

    @Test
    @DisplayName("assignMemberRoles 应校验角色归属并更新既有成员角色")
    void shouldAssignMemberRolesWithValidation() {
        when(tenantRepository.findByTenantIdForUpdate("t_acme"))
                .thenReturn(Optional.of(Tenant.create("t_acme", "Acme", null, null, null, null, null, null)));
        TenantMember member = TenantMember.create("t_acme", 10L, false, Set.of(1L));
        when(tenantMemberRepository.findByTenantIdAndAccountIdWithRoles("t_acme", 10L))
                .thenReturn(Optional.of(member));

        command.assignMemberRoles("t_acme", 10L, Set.of(5L));

        verify(roleValidationPort).validateRolesForTenant("t_acme", Set.of(5L));
        assertThat(member.getRoleIds()).containsExactly(5L);
        verify(tenantMemberRepository).save(member);
    }

    @Test
    @DisplayName("assignMemberRoles：单租户默认租户缺失成员时自动补建，多租户模式缺失成员时抛出 404")
    void shouldCreateDefaultMemberInSingleTenantModeAndRejectMissingInMultiTenantMode() {
        when(tenantRepository.findByTenantIdForUpdate("0")).thenReturn(Optional.of(Tenant.createDefault("0", "默认租户")));
        when(tenantMemberRepository.findByTenantIdAndAccountIdWithRoles("0", 10L))
                .thenReturn(Optional.empty());

        command.assignMemberRoles("0", 10L, Set.of(5L));

        verify(roleValidationPort).validateRolesForTenant("0", Set.of(5L));
        ArgumentCaptor<TenantMember> captor = ArgumentCaptor.forClass(TenantMember.class);
        verify(tenantMemberRepository).save(captor.capture());
        assertThat(captor.getValue().getTenantId()).isEqualTo("0");
        assertThat(captor.getValue().getAccountId()).isEqualTo(10L);
        assertThat(captor.getValue().getRoleIds()).containsExactly(5L);

        TenantProperties props = new TenantProperties();
        props.setEnabled(true);
        TenantRuntime.configureForTest(props);
        when(tenantMemberRepository.findByTenantIdAndAccountIdWithRoles("0", 20L))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> command.assignMemberRoles("0", 20L, Set.of(5L)))
                .isInstanceOf(NotFoundException.class)
                .extracting(e -> ((NotFoundException) e).getErrorCode())
                .isEqualTo(TenantErrorCode.TENANT_MEMBER_NOT_FOUND);
    }

    @Test
    @DisplayName("一分钟内从 B 切回 A 必须刷新 A，连续触达 A 只写一次")
    void shouldRefreshAOnceWhenReturningFromBWithinThrottleWindow() {
        var first = TenantMember.create("t_acme", 42L, false, Set.of(10L));
        var second = TenantMember.create("t_beta", 42L, false, Set.of(11L));
        first.touchLastActive(LocalDateTime.now().minusSeconds(20));
        second.touchLastActive(LocalDateTime.now().minusSeconds(10));
        when(tenantMemberRepository.findByTenantIdAndAccountId("t_acme", 42L))
                .thenReturn(Optional.of(first));
        when(tenantMemberRepository.findByAccountIdAndStatusWithRoles(42L, TenantMemberStatus.ACTIVE))
                .thenReturn(List.of(first, second));

        command.touchLastActive("t_acme", 42L);
        command.touchLastActive("t_acme", 42L);

        verify(tenantMemberRepository).save(first);
        assertThat(first.getLastActiveAt()).isAfter(second.getLastActiveAt());
    }

    @Test
    @DisplayName("touchLastActive 应刷新活跃时间并在 1 分钟内节流跳过写入")
    void shouldTouchLastActiveAndThrottleWithinOneMinute() {
        TenantMember member = TenantMember.create("t_acme", 42L, false, Set.of(10L));
        when(tenantMemberRepository.findByTenantIdAndAccountId("t_acme", 42L))
                .thenReturn(Optional.of(member));

        command.touchLastActive("t_acme", 42L);
        assertThat(member.getLastActiveAt()).isNotNull();
        verify(tenantMemberRepository).save(member);

        // 1 分钟内再次调用应被节流跳过
        TenantMember recent = TenantMember.create("t_acme", 43L, false, Set.of(10L));
        recent.touchLastActive(LocalDateTime.now().minusSeconds(15));
        when(tenantMemberRepository.findByTenantIdAndAccountId("t_acme", 43L))
                .thenReturn(Optional.of(recent));

        command.touchLastActive("t_acme", 43L);
        verify(tenantMemberRepository, never()).save(recent);
    }

    @Test
    @DisplayName("removeAllMembershipsForAccount 应按租户编码升序加锁并清理成员，唯一 Owner 注销时允许待接管")
    void shouldLockTenantsInOrderAndAllowOrphanedTenantOnSoleOwnerAccountDeletion() {
        Tenant tA = Tenant.create("t_alpha", "Alpha", null, null, null, null, null, null);
        Tenant tB = Tenant.create("t_beta", "Beta", null, null, null, null, null, null);
        TenantMember ownerInA = TenantMember.create("t_alpha", 77L, true, Set.of(1L));
        TenantMember memberInB = TenantMember.create("t_beta", 77L, false, Set.of(2L));

        when(tenantMemberRepository.findDistinctTenantIdsByAccountId(77L))
                .thenReturn(List.of("t_beta", "t_alpha", "t_beta"));
        when(tenantRepository.findByTenantIdForUpdate("t_alpha")).thenReturn(Optional.of(tA));
        when(tenantRepository.findByTenantIdForUpdate("t_beta")).thenReturn(Optional.of(tB));
        when(tenantMemberRepository.findByTenantIdAndAccountId("t_alpha", 77L)).thenReturn(Optional.of(ownerInA));
        when(tenantMemberRepository.findByTenantIdAndAccountId("t_beta", 77L)).thenReturn(Optional.of(memberInB));
        when(tenantMemberRepository.countByTenantIdAndOwnerTrueAndStatus("t_alpha", TenantMemberStatus.ACTIVE))
                .thenReturn(0L);

        command.removeAllMembershipsForAccount(77L);

        var order = inOrder(tenantRepository, tenantMemberRepository);
        order.verify(tenantRepository).findByTenantIdForUpdate("t_alpha");
        order.verify(tenantMemberRepository).findByTenantIdAndAccountId("t_alpha", 77L);
        order.verify(tenantMemberRepository).delete(ownerInA);
        order.verify(tenantMemberRepository).flush();
        order.verify(tenantMemberRepository).countByTenantIdAndOwnerTrueAndStatus("t_alpha", TenantMemberStatus.ACTIVE);
        order.verify(tenantRepository).findByTenantIdForUpdate("t_beta");
        order.verify(tenantMemberRepository).findByTenantIdAndAccountId("t_beta", 77L);
        order.verify(tenantMemberRepository).delete(memberInB);
        order.verify(tenantMemberRepository).flush();
        verify(tenantMemberRepository, never())
                .countByTenantIdAndOwnerTrueAndStatus("t_beta", TenantMemberStatus.ACTIVE);
    }

    @Test
    @DisplayName("removeAllMembershipsForAccount：无任何成员关系时直接返回不加锁")
    void shouldReturnEarlyWhenAccountHasNoMemberships() {
        when(tenantMemberRepository.findDistinctTenantIdsByAccountId(88L)).thenReturn(List.of());

        command.removeAllMembershipsForAccount(88L);

        verify(tenantRepository, never()).findByTenantIdForUpdate(any());
        verify(tenantMemberRepository, never()).delete(any(TenantMember.class));
    }

    @Test
    @DisplayName("removeAllMembershipsForAccount：锁后成员已消失、租户已缺失或尚余其他 Owner 均安全处理")
    void shouldHandleEdgeCasesOnAccountDeletionCleanup() {
        Tenant existingTenant = Tenant.create("t_multi_owner", "Multi", null, null, null, null, null, null);
        TenantMember orphanMember = TenantMember.create("t_deleted_tenant", 99L, true, Set.of());
        TenantMember oneOfTwoOwners = TenantMember.create("t_multi_owner", 99L, true, Set.of());

        when(tenantMemberRepository.findDistinctTenantIdsByAccountId(99L))
                .thenReturn(List.of("t_already_removed", "t_deleted_tenant", "t_multi_owner"));
        when(tenantRepository.findByTenantIdForUpdate("t_already_removed")).thenReturn(Optional.of(existingTenant));
        when(tenantMemberRepository.findByTenantIdAndAccountId("t_already_removed", 99L))
                .thenReturn(Optional.empty());

        when(tenantRepository.findByTenantIdForUpdate("t_deleted_tenant")).thenReturn(Optional.empty());
        when(tenantMemberRepository.findByTenantIdAndAccountId("t_deleted_tenant", 99L))
                .thenReturn(Optional.of(orphanMember));

        when(tenantRepository.findByTenantIdForUpdate("t_multi_owner")).thenReturn(Optional.of(existingTenant));
        when(tenantMemberRepository.findByTenantIdAndAccountId("t_multi_owner", 99L))
                .thenReturn(Optional.of(oneOfTwoOwners));
        when(tenantMemberRepository.countByTenantIdAndOwnerTrueAndStatus("t_multi_owner", TenantMemberStatus.ACTIVE))
                .thenReturn(1L);

        command.removeAllMembershipsForAccount(99L);

        verify(tenantMemberRepository).delete(orphanMember);
        verify(tenantMemberRepository).delete(oneOfTwoOwners);
        verify(tenantMemberRepository, never())
                .countByTenantIdAndOwnerTrueAndStatus("t_deleted_tenant", TenantMemberStatus.ACTIVE);
        verify(tenantMemberRepository)
                .countByTenantIdAndOwnerTrueAndStatus("t_multi_owner", TenantMemberStatus.ACTIVE);
    }
    @Test
    @DisplayName("注销冻结时跨模块分配角色也不能写入")
    void shouldRejectRoleAssignmentWhenClosing() {
        Tenant tenant = Tenant.create("t_acme", "Acme", null, null, null, null, null, null);
        tenant.requestClosure(java.time.LocalDateTime.now());
        when(tenantRepository.findByTenantIdForUpdate("t_acme")).thenReturn(Optional.of(tenant));
        assertThatThrownBy(() -> command.assignMemberRoles("t_acme", 10L, Set.of(5L)))
                .isInstanceOf(com.eagle.common.exception.ForbiddenException.class);
        verifyNoInteractions(tenantMemberRepository, roleValidationPort);
    }
}
