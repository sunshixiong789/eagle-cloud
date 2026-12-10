package com.eagle.system.tenant.application.support;

import com.eagle.common.exception.ForbiddenException;
import com.eagle.common.exception.NotFoundException;
import com.eagle.common.tenant.TenantProperties;
import com.eagle.common.tenant.TenantRuntime;
import com.eagle.system.tenant.domain.model.Tenant;
import com.eagle.system.tenant.domain.model.TenantMember;
import com.eagle.system.tenant.domain.model.enums.TenantErrorCode;
import com.eagle.system.tenant.domain.model.enums.TenantMemberStatus;
import com.eagle.system.tenant.domain.model.enums.TenantStatus;
import com.eagle.system.tenant.domain.port.TenantRoleValidationPort;
import com.eagle.system.tenant.domain.repository.TenantMemberRepository;
import com.eagle.system.tenant.domain.repository.TenantRepository;
import com.eagle.system.tenant.query.TenantAuthorizationSnapshot;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("TenantMembershipQueryImpl 单元测试")
class TenantMembershipQueryImplTest {

    @Mock
    private TenantRepository tenantRepository;

    @Mock
    private TenantMemberRepository tenantMemberRepository;

    @Mock
    private TenantRoleValidationPort roleValidationPort;

    private TenantMembershipQueryImpl query;

    @BeforeEach
    void setUp() {
        query = new TenantMembershipQueryImpl(
                tenantRepository,
                tenantMemberRepository,
                Optional.of(roleValidationPort),
                Optional.empty());
    }

    @AfterEach
    void tearDown() {
        TenantRuntime.reset();
    }

    @Nested
    @DisplayName("resolveAuthorization 指定租户")
    class RequestedTenant {

        @Test
        @DisplayName("指定可用租户且为活跃成员时，返回角色并刷新 lastActiveAt")
        void shouldReturnSnapshotAndRefreshLastActiveForActiveMember() {
            Tenant tenant = Tenant.create("t_acme", "Acme", null, null, null, null, null, null);
            TenantMember member = TenantMember.create("t_acme", 42L, false, Set.of(10L, 11L));
            when(tenantRepository.findByTenantId("t_acme")).thenReturn(Optional.of(tenant));
            when(tenantMemberRepository.findByTenantIdAndAccountIdWithRoles("t_acme", 42L))
                    .thenReturn(Optional.of(member));

            Optional<TenantAuthorizationSnapshot> result = query.resolveAuthorization(42L, "t_acme", false);

            assertThat(result).isPresent();
            assertThat(result.get().tenantId()).isEqualTo("t_acme");
            assertThat(result.get().roleIds()).containsExactlyInAnyOrder(10L, 11L);
            assertThat(result.get().member()).isTrue();
            assertThat(member.getLastActiveAt()).isNotNull();
            verify(tenantMemberRepository).save(member);
        }

        @Test
        @DisplayName("1 分钟内重复解析活跃成员时节流跳过 lastActiveAt 写入")
        void shouldThrottleLastActiveUpdateWithinOneMinute() {
            Tenant tenant = Tenant.create("t_acme", "Acme", null, null, null, null, null, null);
            TenantMember member = TenantMember.create("t_acme", 42L, false, Set.of(10L));
            member.touchLastActive(LocalDateTime.now().minusSeconds(15));
            when(tenantRepository.findByTenantId("t_acme")).thenReturn(Optional.of(tenant));
            when(tenantMemberRepository.findByTenantIdAndAccountIdWithRoles("t_acme", 42L))
                    .thenReturn(Optional.of(member));

            Optional<TenantAuthorizationSnapshot> result = query.resolveAuthorization(42L, "t_acme", false);

            assertThat(result).isPresent();
            verify(tenantMemberRepository, never()).save(any());
        }

        @Test
        @DisplayName("指定租户不存在时抛出 TENANT_NOT_FOUND (404)")
        void shouldRejectMissingTenant() {
            when(tenantRepository.findByTenantId("t_missing")).thenReturn(Optional.empty());

            assertThatThrownBy(() -> query.resolveAuthorization(42L, "t_missing", true))
                    .isInstanceOf(NotFoundException.class)
                    .extracting(e -> ((NotFoundException) e).getErrorCode())
                    .isEqualTo(TenantErrorCode.TENANT_NOT_FOUND);
        }

        @Test
        @DisplayName("指定已停用或已过期租户时抛出 403 ForbiddenException")
        void shouldRejectSuspendedOrExpiredTenant() {
            Tenant suspended = Tenant.create("t_susp", "Susp", null, null, null, null, null, null);
            suspended.suspend();
            when(tenantRepository.findByTenantId("t_susp")).thenReturn(Optional.of(suspended));

            assertThatThrownBy(() -> query.resolveAuthorization(42L, "t_susp", true))
                    .isInstanceOf(ForbiddenException.class)
                    .extracting(e -> ((ForbiddenException) e).getErrorCode())
                    .isEqualTo(TenantErrorCode.TENANT_SUSPENDED);

            Tenant expired = Tenant.create("t_exp", "Exp", null, null, null,
                    LocalDateTime.now().minusMinutes(5), null, null);
            when(tenantRepository.findByTenantId("t_exp")).thenReturn(Optional.of(expired));

            assertThatThrownBy(() -> query.resolveAuthorization(42L, "t_exp", false))
                    .isInstanceOf(ForbiddenException.class)
                    .extracting(e -> ((ForbiddenException) e).getErrorCode())
                    .isEqualTo(TenantErrorCode.TENANT_EXPIRED);
        }

        @Test
        @DisplayName("指定可用租户但成员已被禁用时，普通用户抛出 TENANT_MEMBER_DISABLED (403)")
        void shouldRejectDisabledMember() {
            Tenant tenant = Tenant.create("t_acme", "Acme", null, null, null, null, null, null);
            TenantMember disabled = TenantMember.create("t_acme", 42L, false, Set.of(10L));
            disabled.disable();
            when(tenantRepository.findByTenantId("t_acme")).thenReturn(Optional.of(tenant));
            when(tenantMemberRepository.findByTenantIdAndAccountIdWithRoles("t_acme", 42L))
                    .thenReturn(Optional.of(disabled));

            assertThatThrownBy(() -> query.resolveAuthorization(42L, "t_acme", false))
                    .isInstanceOf(ForbiddenException.class)
                    .extracting(e -> ((ForbiddenException) e).getErrorCode())
                    .isEqualTo(TenantErrorCode.TENANT_MEMBER_DISABLED);
        }

        @Test
        @DisplayName("非成员普通用户访问指定租户时抛出 TENANT_ACCESS_DENIED (403)")
        void shouldRejectNonMemberUser() {
            Tenant tenant = Tenant.create("t_acme", "Acme", null, null, null, null, null, null);
            when(tenantRepository.findByTenantId("t_acme")).thenReturn(Optional.of(tenant));
            when(tenantMemberRepository.findByTenantIdAndAccountIdWithRoles("t_acme", 42L))
                    .thenReturn(Optional.empty());

            assertThatThrownBy(() -> query.resolveAuthorization(42L, "t_acme", false))
                    .isInstanceOf(ForbiddenException.class)
                    .extracting(e -> ((ForbiddenException) e).getErrorCode())
                    .isEqualTo(TenantErrorCode.TENANT_ACCESS_DENIED);
        }

        @Test
        @DisplayName("平台超级管理员即使非成员也可进入任意可用租户")
        void shouldAllowPlatformSuperAdminWithoutMembership() {
            Tenant tenant = Tenant.create("t_acme", "Acme", null, null, null, null, null, null);
            when(tenantRepository.findByTenantId("t_acme")).thenReturn(Optional.of(tenant));
            when(tenantMemberRepository.findByTenantIdAndAccountIdWithRoles("t_acme", 1L))
                    .thenReturn(Optional.empty());

            Optional<TenantAuthorizationSnapshot> result = query.resolveAuthorization(1L, "t_acme", true);

            assertThat(result).contains(new TenantAuthorizationSnapshot("t_acme", Set.of(), false));
            verify(tenantMemberRepository, never()).save(any());
        }
    }

    @Nested
    @DisplayName("resolveAuthorization 未指定租户自动挑选")
    class AutoSelectTenant {

        @Test
        @DisplayName("按 lastActiveAt DESC -> 默认租户 0 -> joinedAt ASC 排序挑选可用租户")
        void shouldSelectTenantByPriorityOrder() {
            Tenant t0 = Tenant.createDefault("0", "默认租户");
            Tenant t1 = Tenant.create("t_one", "One", null, null, null, null, null, null);
            Tenant t2 = Tenant.create("t_two", "Two", null, null, null, null, null, null);
            Tenant tSusp = Tenant.create("t_susp", "Susp", null, null, null, null, null, null);
            tSusp.suspend();

            TenantMember m0 = TenantMember.create("0", 42L, false, Set.of(1L));
            TenantMember m1 = TenantMember.create("t_one", 42L, false, Set.of(2L));
            TenantMember m2 = TenantMember.create("t_two", 42L, false, Set.of(3L));
            TenantMember mSusp = TenantMember.create("t_susp", 42L, false, Set.of(4L));
            // 停用租户即便最近活跃时间更新，也应被过滤
            mSusp.touchLastActive(LocalDateTime.now().minusMinutes(5));
            m2.touchLastActive(LocalDateTime.now().minusHours(1));

            when(tenantMemberRepository.findByAccountIdAndStatusWithRoles(42L, TenantMemberStatus.ACTIVE))
                    .thenReturn(List.of(m0, m1, m2, mSusp));
            when(tenantRepository.findByTenantIdIn(any()))
                    .thenReturn(List.of(t0, t1, t2, tSusp));

            Optional<TenantAuthorizationSnapshot> result = query.resolveAuthorization(42L, null, false);

            assertThat(result).isPresent();
            assertThat(result.get().tenantId()).isEqualTo("t_two");
            assertThat(result.get().roleIds()).containsExactly(3L);
            verify(tenantMemberRepository).save(m2);
        }

        @Test
        @DisplayName("无 lastActiveAt 时优先默认租户 0")
        void shouldPreferDefaultTenantWhenNoLastActiveAt() {
            Tenant t0 = Tenant.createDefault("0", "默认租户");
            Tenant t1 = Tenant.create("t_one", "One", null, null, null, null, null, null);
            TenantMember m1 = TenantMember.create("t_one", 42L, false, Set.of(2L));
            TenantMember m0 = TenantMember.create("0", 42L, false, Set.of(1L));

            when(tenantMemberRepository.findByAccountIdAndStatusWithRoles(42L, TenantMemberStatus.ACTIVE))
                    .thenReturn(List.of(m1, m0));
            when(tenantRepository.findByTenantIdIn(any())).thenReturn(List.of(t1, t0));

            Optional<TenantAuthorizationSnapshot> result = query.resolveAuthorization(42L, null, false);

            assertThat(result).isPresent();
            assertThat(result.get().tenantId()).isEqualTo("0");
        }

        @Test
        @DisplayName("无任何可用成员关系时返回 Optional.empty()")
        void shouldReturnEmptyWhenNoAvailableMembership() {
            when(tenantMemberRepository.findByAccountIdAndStatusWithRoles(42L, TenantMemberStatus.ACTIVE))
                    .thenReturn(List.of());

            assertThat(query.resolveAuthorization(42L, null, false)).isEmpty();
        }
    }

    @Nested
    @DisplayName("其他 OHS 协同方法")
    class OtherOhsMethods {

        @Test
        @DisplayName("ensureDefaultTenantExists 幂等初始化默认租户")
        void shouldEnsureDefaultTenantExistsIdempotently() {
            TenantProperties props = new TenantProperties();
            props.setDefaultTenantId("0");
            TenantRuntime.configureForTest(props);

            when(tenantRepository.existsByTenantId("0")).thenReturn(false).thenReturn(true);
            query.ensureDefaultTenantExists();
            query.ensureDefaultTenantExists();

            ArgumentCaptor<Tenant> captor = ArgumentCaptor.forClass(Tenant.class);
            verify(tenantRepository).save(captor.capture());
            assertThat(captor.getValue().getTenantId()).isEqualTo("0");
        }

        @Test
        @DisplayName("syncDefaultTenantMembership 支持新建与更新并保留已有 Owner")
        void shouldSyncDefaultTenantMembership() {
            when(tenantRepository.existsByTenantId("0")).thenReturn(true);
            when(tenantMemberRepository.findByTenantIdAndAccountIdWithRoles("0", 42L))
                    .thenReturn(Optional.empty());

            query.syncDefaultTenantMembership(42L, Set.of(1L, 2L), true);

            ArgumentCaptor<TenantMember> createdCaptor = ArgumentCaptor.forClass(TenantMember.class);
            verify(tenantMemberRepository).save(createdCaptor.capture());
            assertThat(createdCaptor.getValue().isOwner()).isTrue();
            assertThat(createdCaptor.getValue().getRoleIds()).containsExactlyInAnyOrder(1L, 2L);

            TenantMember existing = TenantMember.create("0", 42L, true, Set.of(1L));
            when(tenantMemberRepository.findByTenantIdAndAccountIdWithRoles("0", 42L))
                    .thenReturn(Optional.of(existing));
            query.syncDefaultTenantMembership(42L, Set.of(3L), false);

            assertThat(existing.isOwner()).isTrue();
            assertThat(existing.getRoleIds()).containsExactly(3L);
        }

        @Test
        @DisplayName("成员、角色与活跃租户查询方法应准确委托仓储")
        void shouldQueryMembersRolesAndActiveTenants() {
            TenantMember m1 = TenantMember.create("t_acme", 10L, true, Set.of(100L, 101L));
            TenantMember m2 = TenantMember.create("t_acme", 20L, false, Set.of(101L));
            when(tenantMemberRepository.findAccountIdsByTenantIdAndStatus("t_acme", TenantMemberStatus.ACTIVE))
                    .thenReturn(List.of(10L, 20L));
            when(tenantMemberRepository.findByTenantIdAndAccountIdInAndStatusWithRoles(
                    eq("t_acme"), any(), eq(TenantMemberStatus.ACTIVE)))
                    .thenReturn(List.of(m1, m2));
            when(tenantMemberRepository.findAccountIdsByTenantIdAndStatusAndRoleId(
                    "t_acme", TenantMemberStatus.ACTIVE, 101L))
                    .thenReturn(List.of(10L, 20L));

            Tenant active = Tenant.create("t_acme", "Acme", null, null, null, null, null, null);
            Tenant expired = Tenant.create("t_exp", "Exp", null, null, null,
                    LocalDateTime.now().minusDays(1), null, null);
            when(tenantRepository.findByStatus(TenantStatus.ACTIVE)).thenReturn(List.of(active, expired));

            assertThat(query.findMemberAccountIds("t_acme")).containsExactlyInAnyOrder(10L, 20L);
            Map<Long, Set<Long>> rolesMap = query.findMemberRoleIdsByAccountIds("t_acme", List.of(10L, 20L));
            assertThat(rolesMap.get(10L)).containsExactlyInAnyOrder(100L, 101L);
            assertThat(rolesMap.get(20L)).containsExactly(101L);
            assertThat(query.findMemberAccountIdsByRoleId("t_acme", 101L)).containsExactlyInAnyOrder(10L, 20L);
            assertThat(query.findAllActiveTenantIds()).containsExactly("t_acme");
        }

        @Test
        @DisplayName("assignMemberRoles 应校验角色归属并更新成员角色")
        void shouldAssignMemberRolesWithValidation() {
            TenantMember member = TenantMember.create("t_acme", 10L, false, Set.of(1L));
            when(tenantMemberRepository.findByTenantIdAndAccountIdWithRoles("t_acme", 10L))
                    .thenReturn(Optional.of(member));

            query.assignMemberRoles("t_acme", 10L, Set.of(5L));

            verify(roleValidationPort).validateRolesForTenant("t_acme", Set.of(5L));
            assertThat(member.getRoleIds()).containsExactly(5L);
            verify(tenantMemberRepository).save(member);
        }

        @Test
        @DisplayName("removeAllMembershipsForAccount 应按租户编码升序加锁并清理成员，唯一 Owner 注销时允许待接管")
        void shouldLockTenantsInOrderAndAllowOrphanedTenantOnSoleOwnerAccountDeletion() {
            Tenant tA = Tenant.create("t_alpha", "Alpha", null, null, null, null, null, null);
            Tenant tB = Tenant.create("t_beta", "Beta", null, null, null, null, null, null);
            TenantMember ownerInA = TenantMember.create("t_alpha", 77L, true, Set.of(1L));
            TenantMember memberInB = TenantMember.create("t_beta", 77L, false, Set.of(2L));

            // 故意返回乱序，验证服务层按字典序升序锁租户以防死锁
            when(tenantMemberRepository.findDistinctTenantIdsByAccountId(77L))
                    .thenReturn(List.of("t_beta", "t_alpha", "t_beta"));
            when(tenantRepository.findByTenantIdForUpdate("t_alpha")).thenReturn(Optional.of(tA));
            when(tenantRepository.findByTenantIdForUpdate("t_beta")).thenReturn(Optional.of(tB));
            when(tenantMemberRepository.findByTenantIdAndAccountId("t_alpha", 77L)).thenReturn(Optional.of(ownerInA));
            when(tenantMemberRepository.findByTenantIdAndAccountId("t_beta", 77L)).thenReturn(Optional.of(memberInB));
            when(tenantMemberRepository.countByTenantIdAndOwnerTrueAndStatus("t_alpha", TenantMemberStatus.ACTIVE))
                    .thenReturn(0L);

            query.removeAllMembershipsForAccount(77L);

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

            query.removeAllMembershipsForAccount(88L);

            verify(tenantRepository, never()).findByTenantIdForUpdate(any());
            verify(tenantMemberRepository, never()).delete(any(TenantMember.class));
        }
    }
}
