package com.eagle.system.userrole.application.service;

import com.eagle.system.userrole.domain.port.RoleWriteGuard;
import com.eagle.common.exception.ForbiddenException;
import com.eagle.common.exception.NotFoundException;
import com.eagle.common.tenant.TenantContextErrorCode;
import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.common.tenant.TenantProperties;
import com.eagle.common.tenant.TenantRuntime;
import com.eagle.system.tenant.command.TenantMembershipCommand;
import com.eagle.system.tenant.query.TenantMembershipQuery;
import com.eagle.system.userrole.application.command.UserSearchQuery;
import com.eagle.system.userrole.application.dto.AssignedRoleView;
import com.eagle.system.userrole.application.dto.UserView;
import com.eagle.system.userrole.application.query.UserRoleStatisticsQuery;
import com.eagle.system.userrole.application.support.UserPageLocalQuery;
import com.eagle.system.userrole.config.AdminProperties;
import com.eagle.system.userrole.domain.model.Role;
import com.eagle.system.userrole.domain.model.User;
import com.eagle.system.userrole.domain.model.enums.RoleStatus;
import com.eagle.system.userrole.domain.model.valueobject.UserProfile;
import com.eagle.system.userrole.domain.port.AccountQueryPort;
import com.eagle.system.userrole.domain.port.LoginHistoryPort;
import com.eagle.system.userrole.domain.repository.RoleRepository;
import com.eagle.system.userrole.domain.repository.UserRepository;
import com.eagle.system.userrole.domain.port.MemberUserReads;
import com.eagle.system.userrole.domain.repository.UserSummary;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("多租户 userrole 查询与统计隔离")
class UserRoleTenantScopingTest {

    @Mock
    private UserRepository userRepository;
    @Mock
    private RoleRepository roleRepository;
    @Mock
    private LoginHistoryPort loginHistoryPort;
    @Mock
    private AccountQueryPort accountsPort;
    @Mock
    private TenantMembershipQuery tenantMembershipQuery;
    @Mock
    private TenantMembershipCommand tenantMembershipCommand;

    @Mock MemberUserReads reads;
    private AdminProperties adminProperties;
    private UserApplicationService userService;
    private RoleApplicationService roleService;
    private UserRoleStatisticsApplicationService statisticsService;

    @BeforeEach
    void setUp() {
        TenantProperties props = new TenantProperties();
        props.setEnabled(true);
        TenantRuntime.configureForTest(props);
        adminProperties = new AdminProperties();
        adminProperties.setUsername("root");
        var localQuery = new UserPageLocalQuery(userRepository, roleRepository);
        userService = new UserApplicationService(
                userRepository,
                roleRepository,
                localQuery,
                loginHistoryPort,
                accountsPort,
                adminProperties,
                tenantMembershipQuery,
                tenantMembershipCommand, reads);
        roleService = new RoleApplicationService(roleRepository, reads, tenantMembershipQuery, mock(RoleWriteGuard.class),
                mock(org.springframework.transaction.PlatformTransactionManager.class));
        statisticsService = new UserRoleStatisticsApplicationService(
                userRepository, roleRepository, adminProperties, accountsPort, reads);
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
        TenantRuntime.reset();
    }

    @Test
    @DisplayName("开启多租户时 queryUsers 按当前租户成员账号筛选并加载租户成员角色")
    void shouldScopeQueryUsersToCurrentTenantAndLoadTenantRoles() {
        TenantContextHolder.setTenantId("t-alpha");
        Pageable pageable = PageRequest.of(0, 10);
        User alice = createUser(10L, 1001L, "alice");
        Role role = createRole(30L, "部门管理员", "dept_admin");

        when(reads.active("t-alpha")).thenReturn(Specification.unrestricted());
        when(userRepository.findAll(any(Specification.class), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(alice), pageable, 1));
        when(tenantMembershipQuery.findMemberRoleIdsByAccountIds("t-alpha", Set.of(1001L)))
                .thenReturn(Map.of(1001L, Set.of(30L)));
        when(roleRepository.findAllById(Set.of(30L))).thenReturn(List.of(role));
        when(accountsPort.findAccounts(Set.of(1001L))).thenReturn(List.of());
        when(accountsPort.findOnlineAccountIds("t-alpha", Set.of(1001L))).thenReturn(Set.of(1001L));
        when(accountsPort.findBlacklists(Set.of(1001L))).thenReturn(Map.of());
        when(loginHistoryPort.latestSuccessfulLogins(Set.of("alice"))).thenReturn(Map.of());

        Page<UserView> result = userService.queryUsers(new UserSearchQuery("ali", null, null), pageable);

        assertThat(result.getContent()).hasSize(1);
        assertThat(result.getContent().getFirst().online()).isTrue();
        assertThat(result.getContent().getFirst().roles())
                .extracting(AssignedRoleView::roleCode)
                .containsExactly("dept_admin");
        verify(reads).active("t-alpha");
    }

    @Test
    @DisplayName("开启多租户时当前租户无成员则 queryUsers 直接返回空分页")
    void shouldReturnEmptyPageWhenTenantHasNoMembers() {
        TenantContextHolder.setTenantId("t-empty");
        Pageable pageable = PageRequest.of(0, 10);
        when(reads.active("t-empty")).thenReturn(Specification.unrestricted());
        when(userRepository.findAll(any(Specification.class), any(Pageable.class))).thenReturn(Page.empty());

        Page<UserView> result = userService.queryUsers(pageable);

        assertThat(result.isEmpty()).isTrue();
        verifyNoInteractions(accountsPort, loginHistoryPort);
    }

    @Test
    @DisplayName("开启多租户且租户上下文缺失时 queryUsers 拒绝访问")
    void shouldRejectQueryUsersWhenTenantContextMissing() {
        assertThatThrownBy(() -> userService.queryUsers(PageRequest.of(0, 10)))
                .isInstanceOf(ForbiddenException.class)
                .hasFieldOrPropertyWithValue("errorCode", TenantContextErrorCode.TENANT_CONTEXT_MISSING);
    }

    @Test
    @DisplayName("开启多租户时 queryUserSummaries 仅查询当前租户成员摘要")
    void shouldScopeQueryUserSummariesToCurrentTenant() {
        TenantContextHolder.setTenantId("t-alpha");
        Pageable pageable = PageRequest.of(0, 10);
        UserSummary summary = mock(UserSummary.class);
        when(reads.summaries("t-alpha", pageable))
                .thenReturn(new PageImpl<>(List.of(summary), pageable, 1));

        Page<UserSummary> result = userService.queryUserSummaries(pageable);

        assertThat(result.getContent()).containsExactly(summary);
    }

    @Test
    @DisplayName("开启多租户时 getUserById 与 getUserRoles 拒绝读取非当前租户成员")
    void shouldRejectGetUserAndRolesOutsideActiveTenant() {
        TenantContextHolder.setTenantId("t-alpha");
        User outsider = createUser(20L, 2002L, "outsider");
        when(userRepository.findById(20L)).thenReturn(Optional.of(outsider));
        when(tenantMembershipQuery.findMemberRoleIdsByAccountIds("t-alpha", List.of(2002L)))
                .thenReturn(Map.of());

        assertThatThrownBy(() -> userService.getUserById(20L))
                .isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> userService.getUserRoles(20L))
                .isInstanceOf(NotFoundException.class);
    }

    @Test
    @DisplayName("开启多租户时 getUserRoles 返回当前租户成员角色而非全局表角色")
    void shouldReturnTenantScopedRolesInGetUserRoles() {
        TenantContextHolder.setTenantId("t-alpha");
        User member = createUser(10L, 1001L, "alice");
        Role role = createRole(31L, "编辑", "editor");
        when(userRepository.findById(10L)).thenReturn(Optional.of(member));
        when(tenantMembershipQuery.findMemberRoleIdsByAccountIds("t-alpha", List.of(1001L)))
                .thenReturn(Map.of(1001L, Set.of(31L)));
        when(roleRepository.findAllById(Set.of(31L))).thenReturn(List.of(role));

        List<AssignedRoleView> roles = userService.getUserRoles(10L);

        assertThat(roles).extracting(AssignedRoleView::roleCode).containsExactly("editor");
    }

    @Test
    @DisplayName("开启多租户时 getUsersByRoleId 按租户成员角色关系筛选用户")
    void shouldScopeGetUsersByRoleIdToCurrentTenant() {
        TenantContextHolder.setTenantId("t-alpha");
        Role role = createRole(30L, "部门管理员", "dept_admin");
        User member = createUser(10L, 1001L, "alice");
        Pageable pageable = PageRequest.of(0, 10);

        when(roleRepository.findById(30L)).thenReturn(Optional.of(role));
        when(reads.byRole("t-alpha", 30L, pageable))
                .thenReturn(new PageImpl<>(List.of(member), pageable, 1));

        Page<User> result = roleService.getUsersByRoleId(30L, pageable);

        assertThat(result.getContent()).containsExactly(member);
    }

    @Test
    @DisplayName("开启多租户时统计服务按当前租户成员统计且不请求全局账号总数")
    void shouldScopeUserRoleStatisticsToCurrentTenant() {
        TenantContextHolder.setTenantId("t-alpha");
        LocalDateTime since = LocalDateTime.of(2026, 12, 1, 0, 0);
        when(reads.counts("t-alpha", "root", since)).thenReturn(new MemberUserReads.Counts(2, 1));
        when(roleRepository.count()).thenReturn(4L);
        when(roleRepository.countByStatus(RoleStatus.NORMAL)).thenReturn(3L);

        UserRoleStatisticsQuery.Counts counts = statisticsService.countSince(since);

        assertThat(counts).isEqualTo(new UserRoleStatisticsQuery.Counts(2L, 1L, 4L, 3L));
        verifyNoInteractions(accountsPort);
    }

    @Test
    @DisplayName("开启多租户且无成员或未绑定租户时统计用户数返回 0")
    void shouldReturnZeroUserCountsWhenUnboundOrEmptyTenant() {
        LocalDateTime since = LocalDateTime.of(2026, 12, 1, 0, 0);
        when(roleRepository.count()).thenReturn(0L);
        when(roleRepository.countByStatus(RoleStatus.NORMAL)).thenReturn(0L);

        UserRoleStatisticsQuery.Counts unbound = statisticsService.countSince(since);
        assertThat(unbound).isEqualTo(new UserRoleStatisticsQuery.Counts(0L, 0L, 0L, 0L));

        TenantContextHolder.setTenantId("t-empty");
        when(reads.counts("t-empty", "root", since)).thenReturn(new MemberUserReads.Counts(0, 0));
        UserRoleStatisticsQuery.Counts empty = statisticsService.countSince(since);
        assertThat(empty).isEqualTo(new UserRoleStatisticsQuery.Counts(0L, 0L, 0L, 0L));
        verifyNoInteractions(accountsPort, userRepository);
    }

    @Test
    @DisplayName("空白租户上下文不会退回全平台统计")
    void shouldSkipAccountReadsWhenTenantIsBlank() {
        try (var holder = org.mockito.Mockito.mockStatic(TenantContextHolder.class)) {
            holder.when(TenantContextHolder::getTenantId).thenReturn("  ");
            assertThat(statisticsService.countSince(LocalDateTime.now()))
                    .isEqualTo(new UserRoleStatisticsQuery.Counts(0, 0, 0, 0));
            verifyNoInteractions(accountsPort, userRepository, reads);
        }
    }

    private User createUser(Long id, Long accountId, String username) {
        User user = User.create(accountId, username, username + "@example.com",
                new UserProfile(null, username, username, null, null));
        ReflectionTestUtils.setField(user, "id", id);
        return user;
    }

    private Role createRole(Long id, String name, String code) {
        Role role = Role.create(name, code, null, 1);
        ReflectionTestUtils.setField(role, "id", id);
        return role;
    }
}
