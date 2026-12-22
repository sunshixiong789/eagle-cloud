package com.eagle.system.tenant.application.support;

import com.eagle.common.exception.ForbiddenException;
import com.eagle.common.exception.NotFoundException;
import com.eagle.common.tenant.TenantRuntime;
import com.eagle.system.tenant.domain.model.Tenant;
import com.eagle.system.tenant.domain.model.TenantMember;
import com.eagle.system.tenant.domain.model.enums.TenantErrorCode;
import com.eagle.system.tenant.domain.model.enums.TenantMemberStatus;
import com.eagle.system.tenant.domain.model.enums.TenantStatus;
import com.eagle.system.tenant.domain.repository.TenantMemberRepository;
import com.eagle.system.tenant.domain.repository.TenantRepository;
import com.eagle.system.tenant.query.TenantAuthorizationSnapshot;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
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
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("TenantMembershipQueryImpl 单元测试（纯只读查询）")
class TenantMembershipQueryImplTest {

    @Mock
    private TenantRepository tenantRepository;

    @Mock
    private TenantMemberRepository tenantMemberRepository;

    private TenantMembershipQueryImpl query;

    @BeforeEach
    void setUp() {
        query = new TenantMembershipQueryImpl(tenantRepository, tenantMemberRepository);
    }

    @AfterEach
    void tearDown() {
        TenantRuntime.reset();
    }

    @Nested
    @DisplayName("resolveAuthorization 指定租户")
    class RequestedTenant {

        @Test
        @DisplayName("指定可用租户且为活跃成员时，纯只读返回角色快照且不触发写库")
        void shouldReturnSnapshotWithoutWriteSideEffectsForActiveMember() {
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
        @DisplayName("按 lastActiveAt DESC -> 默认租户 0 -> joinedAt ASC 排序挑选可用租户且纯只读")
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
            mSusp.touchLastActive(LocalDateTime.now().minusMinutes(5));
            m2.touchLastActive(LocalDateTime.now().minusHours(1));

            when(tenantMemberRepository.findByAccountIdAndStatusWithRoles(42L, TenantMemberStatus.ACTIVE))
                    .thenReturn(List.of(m0, m1, m2, mSusp));
            when(tenantRepository.findByTenantIdIn(any()))
                    .thenReturn(List.of(t0, t1, t2, tSusp));

            Optional<TenantAuthorizationSnapshot> result = query.resolveAuthorization(42L, null, false);

            assertThat(result).isPresent();
            assertThat(result.get().tenantId()).isEqualTo("t_two");
            assertThat(query.resolvePreferred(42L, "t_one").orElseThrow().tenantId()).isEqualTo("t_one");
            assertThat(query.resolvePreferred(42L, "t_susp").orElseThrow().tenantId()).isEqualTo("t_two");
            assertThat(query.resolvePreferred(42L, "removed").orElseThrow().tenantId()).isEqualTo("t_two");
            assertThat(result.get().roleIds()).containsExactly(3L);
            verify(tenantMemberRepository, never()).save(any());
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

    @Test
    @DisplayName("成员、角色与活跃租户只读查询方法应准确委托仓储")
    void shouldQueryMembersRolesAndActiveTenants() {
        TenantMember m1 = TenantMember.create("t_acme", 10L, true, Set.of(100L, 101L));
        TenantMember m2 = TenantMember.create("t_acme", 20L, false, Set.of(101L));
        when(tenantMemberRepository.findByTenantIdAndAccountIdInAndStatusWithRoles(
                eq("t_acme"), any(), eq(TenantMemberStatus.ACTIVE)))
                .thenReturn(List.of(m1, m2));

        Tenant active = Tenant.create("t_acme", "Acme", null, null, null, null, null, null);
        Tenant expired = Tenant.create("t_exp", "Exp", null, null, null,
                LocalDateTime.now().minusDays(1), null, null);
        when(tenantRepository.findByStatus(TenantStatus.ACTIVE)).thenReturn(List.of(active, expired));

        assertThat(query.activeAccounts("t_acme", null)).isNotNull();
        assertThat(query.activeAccounts("t_acme", 101L)).isNotNull();
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> query.activeAccounts("", null))
                .isInstanceOf(RuntimeException.class);
        Map<Long, Set<Long>> rolesMap = query.findMemberRoleIdsByAccountIds("t_acme", List.of(10L, 20L));
        assertThat(rolesMap.get(10L)).containsExactlyInAnyOrder(100L, 101L);
        assertThat(rolesMap.get(20L)).containsExactly(101L);
        assertThat(query.findAllActiveTenantIds()).containsExactly("t_acme");
    }
}
