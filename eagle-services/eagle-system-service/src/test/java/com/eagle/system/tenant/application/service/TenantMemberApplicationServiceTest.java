package com.eagle.system.tenant.application.service;

import com.eagle.common.exception.ConflictException;
import com.eagle.common.exception.DomainException;
import com.eagle.common.exception.NotFoundException;
import com.eagle.system.tenant.application.command.AddTenantMemberCommand;
import com.eagle.system.tenant.application.command.UpdateTenantMemberRolesCommand;
import com.eagle.system.tenant.application.dto.TenantMemberView;
import com.eagle.system.tenant.domain.model.Tenant;
import com.eagle.system.tenant.domain.model.TenantMember;
import com.eagle.system.tenant.domain.model.enums.TenantErrorCode;
import com.eagle.system.tenant.domain.model.enums.TenantMemberStatus;
import com.eagle.system.tenant.domain.port.TenantAccountLifecyclePort;
import com.eagle.system.tenant.domain.port.TenantRoleValidationPort;
import com.eagle.system.tenant.domain.repository.TenantMemberRepository;
import com.eagle.system.tenant.domain.repository.TenantRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.NoSuchBeanDefinitionException;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("TenantMemberApplicationService 单元测试")
class TenantMemberApplicationServiceTest {

    @Mock
    private TenantAccountLifecyclePort accountLifecycle;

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
                tenantRepository, tenantMemberRepository, roleValidationPort, accountLifecycle);
    }

    @Test
    @DisplayName("成员服务缺少角色校验或账号生命周期端口时应拒绝启动")
    void shouldFailToStartWhenMembershipGuardMissing() {
        var context = new ApplicationContextRunner()
                .withBean(TenantRepository.class, () -> tenantRepository)
                .withBean(TenantMemberRepository.class, () -> tenantMemberRepository)
                .withBean(TenantMemberApplicationService.class);
        context.withBean(TenantAccountLifecyclePort.class, () -> accountLifecycle)
                .run(ctx -> assertThat(ctx.getStartupFailure())
                        .hasRootCauseInstanceOf(NoSuchBeanDefinitionException.class)
                        .hasStackTraceContaining(TenantRoleValidationPort.class.getName()));
        context.withBean(TenantRoleValidationPort.class, () -> roleValidationPort)
                .run(ctx -> assertThat(ctx.getStartupFailure())
                        .hasRootCauseInstanceOf(NoSuchBeanDefinitionException.class)
                        .hasStackTraceContaining(TenantAccountLifecyclePort.class.getName()));
    }

    @Test
    @DisplayName("已注销账号不能重新加入租户，拒绝请求时尚未获取租户锁")
    void shouldRejectNewMemberWhenAccountDeleted() {
        doThrow(NotFoundException.class).when(accountLifecycle).lockForMembership(42L);

        assertThatThrownBy(() -> service.addMember("t_acme", new AddTenantMemberCommand(42L, Set.of(), true)))
                .isInstanceOf(NotFoundException.class);
        verifyNoInteractions(tenantRepository, tenantMemberRepository, roleValidationPort);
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

    @Test
    @DisplayName("listMembers 正常分页查询，租户或成员不存在时返回 404")
    void shouldListMembersAndRejectMissingTenantOrMember() {
        Tenant tenant = Tenant.create("t_acme", "Acme", null, null, null, null, null, null);
        TenantMember member = TenantMember.create("t_acme", 10L, true, Set.of(1L));
        PageRequest pageable = PageRequest.of(0, 10);

        when(tenantRepository.findByTenantId("t_acme")).thenReturn(Optional.of(tenant));
        when(tenantMemberRepository.findByTenantId("t_acme", pageable))
                .thenReturn(new PageImpl<>(List.of(member), pageable, 1));

        Page<TenantMemberView> page = service.listMembers("t_acme", pageable);
        assertThat(page.getContent()).hasSize(1);
        assertThat(page.getContent().getFirst().accountId()).isEqualTo(10L);

        when(tenantRepository.findByTenantId("t_missing")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.listMembers("t_missing", pageable))
                .isInstanceOf(NotFoundException.class)
                .extracting(e -> ((NotFoundException) e).getErrorCode())
                .isEqualTo(TenantErrorCode.TENANT_NOT_FOUND);

        when(tenantRepository.findByTenantIdForUpdate("t_missing")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.addMember("t_missing", new AddTenantMemberCommand(10L, Set.of(), false)))
                .isInstanceOf(NotFoundException.class)
                .extracting(e -> ((NotFoundException) e).getErrorCode())
                .isEqualTo(TenantErrorCode.TENANT_NOT_FOUND);

        when(tenantRepository.findByTenantIdForUpdate("t_acme")).thenReturn(Optional.of(tenant));
        when(tenantMemberRepository.findByTenantIdAndAccountIdWithRoles("t_acme", 404L))
                .thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.updateMemberRoles("t_acme", 404L,
                new UpdateTenantMemberRolesCommand(Set.of(), null)))
                .isInstanceOf(NotFoundException.class)
                .extracting(e -> ((NotFoundException) e).getErrorCode())
                .isEqualTo(TenantErrorCode.TENANT_MEMBER_NOT_FOUND);

        when(tenantMemberRepository.findByTenantIdAndAccountId("t_acme", 404L))
                .thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.removeMember("t_acme", 404L))
                .isInstanceOf(NotFoundException.class)
                .extracting(e -> ((NotFoundException) e).getErrorCode())
                .isEqualTo(TenantErrorCode.TENANT_MEMBER_NOT_FOUND);
    }

    @Test
    @DisplayName("updateMemberRoles / removeMember：支持提升 Owner、保持 Owner 不变、移除普通或已禁用 Owner，并拦截超限角色数")
    void shouldHandlePromoteKeepDisabledOwnerAndRoleLimitBranches() {
        Tenant tenant = Tenant.create("t_acme", "Acme", null, null, null, null, null, null);
        when(tenantRepository.findByTenantIdForUpdate("t_acme")).thenReturn(Optional.of(tenant));

        // 1. 普通成员提升为 Owner（owner=true）
        TenantMember normal = TenantMember.create("t_acme", 20L, false, Set.of(1L));
        when(tenantMemberRepository.findByTenantIdAndAccountIdWithRoles("t_acme", 20L))
                .thenReturn(Optional.of(normal));
        when(tenantMemberRepository.save(normal)).thenReturn(normal);

        TenantMemberView promoted = service.updateMemberRoles("t_acme", 20L,
                new UpdateTenantMemberRolesCommand(Set.of(1L, 2L), true));
        assertThat(promoted.owner()).isTrue();
        assertThat(promoted.roleIds()).containsExactlyInAnyOrder(1L, 2L);

        // 2. owner=null 仅更新角色，不改变已有 Owner 身份
        TenantMemberView kept = service.updateMemberRoles("t_acme", 20L,
                new UpdateTenantMemberRolesCommand(Set.of(3L), null));
        assertThat(kept.owner()).isTrue();
        assertThat(kept.roleIds()).containsExactly(3L);

        // 3. 已禁用 Owner 降级与移除均不触发活跃 Owner 保护校验
        TenantMember disabledOwner = TenantMember.create("t_acme", 21L, true, Set.of());
        disabledOwner.disable();
        when(tenantMemberRepository.findByTenantIdAndAccountIdWithRoles("t_acme", 21L))
                .thenReturn(Optional.of(disabledOwner));
        when(tenantMemberRepository.save(disabledOwner)).thenReturn(disabledOwner);
        TenantMemberView demotedDisabled = service.updateMemberRoles("t_acme", 21L,
                new UpdateTenantMemberRolesCommand(Set.of(), false));
        assertThat(demotedDisabled.owner()).isFalse();

        TenantMember disabledOwnerToRemove = TenantMember.create("t_acme", 22L, true, Set.of());
        disabledOwnerToRemove.disable();
        when(tenantMemberRepository.findByTenantIdAndAccountId("t_acme", 22L))
                .thenReturn(Optional.of(disabledOwnerToRemove));
        service.removeMember("t_acme", 22L);
        verify(tenantMemberRepository).delete(disabledOwnerToRemove);

        TenantMember normalToRemove = TenantMember.create("t_acme", 23L, false, Set.of());
        when(tenantMemberRepository.findByTenantIdAndAccountId("t_acme", 23L))
                .thenReturn(Optional.of(normalToRemove));
        service.removeMember("t_acme", 23L);
        verify(tenantMemberRepository).delete(normalToRemove);
        verify(tenantMemberRepository, never())
                .countByTenantIdAndOwnerTrueAndStatus("t_acme", TenantMemberStatus.ACTIVE);

        // 4. 单成员角色数超过 MAX_ROLES_PER_MEMBER（10）抛出 TENANT_MEMBER_LIMIT_EXCEEDED
        Set<Long> tooManyRoles = LongStream.rangeClosed(1, TenantMember.MAX_ROLES_PER_MEMBER + 1)
                .boxed()
                .collect(Collectors.toSet());
        when(tenantMemberRepository.existsByTenantIdAndAccountId("t_acme", 30L)).thenReturn(false);
        assertThatThrownBy(() -> service.addMember("t_acme", new AddTenantMemberCommand(30L, tooManyRoles, false)))
                .isInstanceOf(DomainException.class)
                .extracting(e -> ((DomainException) e).getErrorCode())
                .isEqualTo(TenantErrorCode.TENANT_MEMBER_LIMIT_EXCEEDED);
    }

    @Test
    @DisplayName("历史未确认成员不能直接提升为 Owner")
    void shouldRejectPromotionWhenAccountUnknown() {
        doThrow(NotFoundException.class).when(accountLifecycle).lockForMembership(42L);
        assertThatThrownBy(() -> service.updateMemberRoles("t_acme", 42L,
                new UpdateTenantMemberRolesCommand(Set.of(), true))).isInstanceOf(NotFoundException.class);
        verifyNoInteractions(tenantRepository, tenantMemberRepository, roleValidationPort);
    }
}
