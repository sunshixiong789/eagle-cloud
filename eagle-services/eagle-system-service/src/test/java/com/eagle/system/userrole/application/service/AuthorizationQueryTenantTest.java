package com.eagle.system.userrole.application.service;

import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.common.tenant.TenantProperties;
import com.eagle.common.tenant.TenantRuntime;
import com.eagle.system.tenant.command.TenantMembershipCommand;
import com.eagle.system.tenant.query.TenantAuthorizationSnapshot;
import com.eagle.system.tenant.query.TenantMembershipQuery;
import com.eagle.system.userrole.application.dto.AuthorizationResult;
import com.eagle.system.userrole.application.event.AccountDeletedMessage;
import com.eagle.system.userrole.application.event.AccountRegisteredMessage;
import com.eagle.system.userrole.application.support.UserPageLocalQuery;
import com.eagle.system.userrole.config.AdminProperties;
import com.eagle.system.userrole.domain.model.Role;
import com.eagle.system.userrole.domain.model.User;
import com.eagle.system.userrole.domain.model.enums.DataScope;
import com.eagle.system.userrole.domain.model.valueobject.UserProfile;
import com.eagle.system.userrole.domain.port.AccountLifecyclePort;
import com.eagle.system.userrole.domain.port.AccountQueryPort;
import com.eagle.system.userrole.domain.port.LoginHistoryPort;
import com.eagle.system.userrole.domain.repository.RoleRepository;
import com.eagle.system.userrole.domain.repository.UserRepository;
import com.eagle.system.userrole.domain.port.MemberUserReads;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("userrole 租户授权查询与权威成员角色协同测试")
class AuthorizationQueryTenantTest {

    @Mock
    private UserRepository userRepository;
    @Mock
    private RoleRepository roleRepository;
    @Mock
    private TenantMembershipQuery tenantMembershipQuery;
    @Mock
    private TenantMembershipCommand tenantMembershipCommand;
    @Mock
    private AccountLifecyclePort accountLifecycle;
    @Mock
    private AdminProperties adminProperties;
    @Mock
    private LoginHistoryPort loginHistoryPort;
    @Mock
    private AccountQueryPort accountQueryPort;

    private AuthorizationQueryApplicationService authQueryService;
    private AccountEventApplicationService accountEventService;
    private UserApplicationService userApplicationService;

    @BeforeEach
    void setUp() {
        authQueryService = new AuthorizationQueryApplicationService(
                userRepository, roleRepository, tenantMembershipQuery, Optional.empty());
        accountEventService = new AccountEventApplicationService(
                userRepository, accountLifecycle, roleRepository, adminProperties,
                tenantMembershipCommand, Optional.empty());
        userApplicationService = new UserApplicationService(
                userRepository, roleRepository,
                new UserPageLocalQuery(userRepository, roleRepository),
                loginHistoryPort, accountQueryPort, adminProperties,
                tenantMembershipQuery, tenantMembershipCommand, org.mockito.Mockito.mock(MemberUserReads.class));
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
        TenantRuntime.reset();
    }

    private void enableMultiTenancy() {
        TenantProperties props = new TenantProperties();
        props.setEnabled(true);
        TenantRuntime.configureForTest(props);
    }

    @Nested
    @DisplayName("AuthorizationQueryApplicationService")
    class AuthorizationResolution {

        @Test
        @DisplayName("旧令牌只在原租户保留全部已签发角色时有效，复核不会改写最近活跃租户")
        void shouldCheckOnlyOriginalTenantAndRolesWhenValidatingGrant() {
            enableMultiTenancy();
            when(userRepository.findByAccountId(42L)).thenReturn(Optional.of(User.create(42L, "alice", null, null)));
            when(tenantMembershipQuery.resolveAuthorization(42L, "t_acme", false))
                    .thenReturn(Optional.of(new TenantAuthorizationSnapshot("t_acme", Set.of(20L), true)));
            when(roleRepository.findAllById(Set.of(20L))).thenReturn(List.of(Role.create("Editor", "editor", null, 1)));

            assertThat(authQueryService.isGrantCurrent(42L, "t_acme", List.of("editor"))).isTrue();
            assertThat(authQueryService.isGrantCurrent(42L, "t_acme", List.of("editor", "admin"))).isFalse();
            assertThat(authQueryService.isGrantCurrent(42L, null, List.of("editor"))).isFalse();
            verify(tenantMembershipQuery, never()).resolveAuthorization(42L, null, false);
            verifyNoInteractions(tenantMembershipCommand);
        }

        @Test
        @DisplayName("单租户复核默认成员角色时拒绝已被撤回的平台管理员权限")
        void shouldRejectStaleAdminWhenDefaultMembershipChanged() {
            when(userRepository.findByAccountId(42L)).thenReturn(Optional.of(User.create(42L, "alice", null, null)));
            when(tenantMembershipQuery.findMemberRoleIdsByAccountIds("0", Set.of(42L)))
                    .thenReturn(Map.of(42L, Set.of(10L)));
            when(roleRepository.findAllById(Set.of(10L))).thenReturn(List.of(Role.create("User", "user", null, 1)));

            assertThat(authQueryService.isGrantCurrent(42L, null, List.of("super_admin"))).isFalse();
            assertThat(authQueryService.isGrantCurrent(42L, null, List.of("user"))).isTrue();
            verifyNoInteractions(tenantMembershipCommand);
        }

        @Test
        @DisplayName("enabled=false 时从默认租户权威成员关系读取角色，且返回 tenantId 为 null")
        void shouldReadDefaultTenantMemberRolesWhenDisabled() {
            User user = User.create(42L, "alice", null,
                    new UserProfile("a.png", "Ali", "Alice", null, null));
            Role ops = Role.create("Ops", "operator", null, 1);
            when(userRepository.findByAccountId(42L)).thenReturn(Optional.of(user));
            when(tenantMembershipQuery.findMemberRoleIdsByAccountIds("0", Set.of(42L)))
                    .thenReturn(Map.of(42L, Set.of(10L)));
            when(roleRepository.findAllById(Set.of(10L))).thenReturn(List.of(ops));

            AuthorizationResult result = authQueryService.findByAccountId(42L, "t_acme").orElseThrow();

            assertThat(result.tenantId()).isNull();
            assertThat(result.roleCodes()).containsExactly("operator");
            verifyNoInteractions(tenantMembershipCommand);
        }

        @Test
        @DisplayName("最近租户只用作选择提示，成员失效后按权威结果回退且不写活跃时间")
        void shouldResolveFallbackWhenPreferredMembershipIsUnavailable() {
            enableMultiTenancy();
            when(userRepository.findByAccountId(42L)).thenReturn(Optional.of(User.create(42L, "alice", null, null)));
            when(tenantMembershipQuery.findMemberRoleIdsByAccountIds("0", Set.of(42L))).thenReturn(Map.of());
            when(tenantMembershipQuery.resolvePreferred(42L, "closed"))
                    .thenReturn(Optional.of(new TenantAuthorizationSnapshot("other", Set.of(), true)));
            assertThat(authQueryService.findPreferred(42L, "closed").orElseThrow().tenantId()).isEqualTo("other");
            verifyNoInteractions(tenantMembershipCommand);
        }

        @Test
        @DisplayName("enabled=true 指定目标租户返回目标租户与启用角色，且查询不刷新活跃时间")
        void shouldResolveRequestedTenantAndActiveRoles() {
            enableMultiTenancy();
            User user = User.create(42L, "alice", null,
                    new UserProfile("a.png", "Ali", "Alice", null, null));
            Role editor = Role.create("Editor", "editor", null, 2);
            Role disabled = Role.create("Disabled", "disabled", null, 3);
            disabled.disable();
            when(userRepository.findByAccountId(42L)).thenReturn(Optional.of(user));
            when(tenantMembershipQuery.findMemberRoleIdsByAccountIds("0", Set.of(42L)))
                    .thenReturn(Map.of());
            when(tenantMembershipQuery.resolveAuthorization(42L, "t_acme", false))
                    .thenReturn(Optional.of(new TenantAuthorizationSnapshot("t_acme", Set.of(20L, 21L), true)));
            when(roleRepository.findAllById(Set.of(20L, 21L))).thenAnswer(inv -> {
                assertThat(TenantContextHolder.getTenantId()).isEqualTo("t_acme");
                return List.of(editor, disabled);
            });

            AuthorizationResult result = authQueryService.findByAccountId(42L, "t_acme").orElseThrow();

            assertThat(result.tenantId()).isEqualTo("t_acme");
            assertThat(result.roleCodes()).containsExactly("editor");
            verifyNoInteractions(tenantMembershipCommand);
        }

        @Test
        @DisplayName("enabled=true 无任何可用租户时返回未绑定快照（tenantId=null, 空角色）")
        void shouldReturnUnboundResultWhenNoTenantAvailable() {
            enableMultiTenancy();
            User user = User.create(42L, "alice", null, null);
            when(userRepository.findByAccountId(42L)).thenReturn(Optional.of(user));
            when(tenantMembershipQuery.findMemberRoleIdsByAccountIds("0", Set.of(42L)))
                    .thenReturn(Map.of());
            when(tenantMembershipQuery.resolveAuthorization(42L, null, false))
                    .thenReturn(Optional.empty());

            AuthorizationResult result = authQueryService.findByAccountId(42L, null).orElseThrow();

            assertThat(result.tenantId()).isNull();
            assertThat(result.roleCodes()).isEmpty();
            verifyNoInteractions(tenantMembershipCommand);
        }

        @Test
        @DisplayName("enabled=true 默认租户 super_admin 非成员进入业务租户时合并 super_admin 角色且不刷新成员活跃时间")
        void shouldMergeSuperAdminRoleWhenEnteringBusinessTenant() {
            enableMultiTenancy();
            User superUser = User.create(1L, "admin", null, null);
            Role superAdminRole = Role.createSystemRole("超级管理员", "super_admin", null, 0, DataScope.ALL);
            Role tenantAdminRole = Role.create("租户管理员", "admin", null, 1);

            when(userRepository.findByAccountId(1L)).thenReturn(Optional.of(superUser));
            when(tenantMembershipQuery.findMemberRoleIdsByAccountIds("0", Set.of(1L)))
                    .thenReturn(Map.of(1L, Set.of(1L)));
            when(roleRepository.findAllById(Set.of(1L))).thenAnswer(inv -> {
                assertThat(TenantContextHolder.getTenantId()).isEqualTo("0");
                return List.of(superAdminRole);
            });
            when(tenantMembershipQuery.resolveAuthorization(1L, "t_acme", true))
                    .thenReturn(Optional.of(new TenantAuthorizationSnapshot("t_acme", Set.of(50L), false)));
            when(roleRepository.findAllById(Set.of(50L))).thenAnswer(inv -> {
                assertThat(TenantContextHolder.getTenantId()).isEqualTo("t_acme");
                return List.of(tenantAdminRole);
            });

            AuthorizationResult result = authQueryService.findByAccountId(1L, "t_acme").orElseThrow();

            assertThat(result.tenantId()).isEqualTo("t_acme");
            assertThat(result.roleCodes()).containsExactlyInAnyOrder("super_admin", "admin");
            verify(tenantMembershipCommand, never()).touchLastActive(any(), any());
        }
    }

    @Nested
    @DisplayName("权威角色写入收口至 tenant::command")
    class AuthoritativeRoleAssignment {

        @Test
        @DisplayName("enabled=false 时注册与分配角色统一写入默认租户 0 成员，不再向 User.roleIds 双写")
        void shouldWriteDefaultTenantMemberAuthoritativelyWhenDisabled() {
            AccountRegisteredMessage msg = new AccountRegisteredMessage();
            msg.setAccountId(100L);
            msg.setUsername("alice");
            Role userRole = Role.create("普通用户", "user", null, 2);
            ReflectionTestUtils.setField(userRole, "id", 7L);
            when(adminProperties.getUsername()).thenReturn("admin");
            when(userRepository.existsByAccountId(100L)).thenReturn(false);
            when(roleRepository.findByRoleCode("user")).thenReturn(Optional.of(userRole));

            accountEventService.onAccountRegistered(msg);
            verify(tenantMembershipCommand).syncDefaultTenantMembership(100L, Set.of(7L), false);

            User savedUser = User.create(100L, "alice", null, null);
            when(userRepository.findById(5L)).thenReturn(Optional.of(savedUser));
            userApplicationService.assignRoles(5L, Set.of(7L, 8L));
            verify(tenantMembershipCommand).assignMemberRoles("0", 100L, Set.of(7L, 8L));
            assertThat(savedUser.getRoleIds()).isEmpty();
        }

        @Test
        @DisplayName("enabled=true 时用户分配角色委托给当前租户成员命令，账号注销清理全部成员关系")
        void shouldAssignTenantMemberRolesAndCleanupOnDelete() {
            enableMultiTenancy();
            User user = User.create(100L, "alice", null, null);
            when(adminProperties.getUsername()).thenReturn("admin");
            when(userRepository.findById(5L)).thenReturn(Optional.of(user));

            TenantContextHolder.runAsTenant("t_acme", () ->
                    userApplicationService.assignRoles(5L, Set.of(20L)));

            verify(tenantMembershipCommand).assignMemberRoles("t_acme", 100L, Set.of(20L));

            AccountDeletedMessage delMsg = new AccountDeletedMessage();
            delMsg.setAccountId(100L);
            when(userRepository.findByAccountId(100L)).thenReturn(Optional.of(user));
            accountEventService.onAccountDeleted(delMsg);
            verify(tenantMembershipCommand).removeAllMembershipsForAccount(eq(100L));
        }
    }
}
