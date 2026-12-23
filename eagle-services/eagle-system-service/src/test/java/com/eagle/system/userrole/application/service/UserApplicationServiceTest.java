package com.eagle.system.userrole.application.service;

import com.eagle.common.exception.AppException;
import com.eagle.common.exception.NotFoundException;
import com.eagle.system.tenant.command.TenantMembershipCommand;
import com.eagle.system.userrole.domain.port.MembershipReads;
import com.eagle.system.userrole.application.command.UpdateProfileCommand;
import com.eagle.system.userrole.application.command.UpdateUserCommand;
import com.eagle.system.userrole.application.command.UserSearchQuery;
import com.eagle.system.userrole.application.dto.AssignedRoleView;
import com.eagle.system.userrole.application.dto.UserView;
import com.eagle.system.userrole.application.support.UserPageLocalQuery;
import com.eagle.system.userrole.config.AdminProperties;
import com.eagle.system.userrole.domain.model.Role;
import com.eagle.system.userrole.domain.model.User;
import com.eagle.system.userrole.domain.model.enums.Gender;
import com.eagle.system.userrole.domain.model.enums.UserErrorCode;
import com.eagle.system.userrole.domain.model.valueobject.UserProfile;
import com.eagle.system.userrole.domain.port.AccountBlacklistSnapshot;
import com.eagle.system.userrole.domain.port.AccountQueryPort;
import com.eagle.system.userrole.domain.port.AccountSnapshot;
import com.eagle.system.userrole.domain.port.LoginHistoryPort;
import com.eagle.system.userrole.domain.repository.RoleRepository;
import com.eagle.system.userrole.domain.repository.UserRepository;
import com.eagle.system.userrole.domain.port.MemberUserReads;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UserApplicationServiceTest {

    private static final Long USER_ID = 100L;
    private static final Long ACCOUNT_ID = 200L;

    @Mock
    UserRepository userRepository;
    @Mock
    RoleRepository roleRepository;
    @Mock
    LoginHistoryPort loginHistoryPort;
    @Mock
    AccountQueryPort accountsPort;
    @Mock
    AdminProperties adminProperties;
    @Mock
    MembershipReads membershipReads;
    @Mock
    TenantMembershipCommand tenantMembershipCommand;
    UserApplicationService service;

    @BeforeEach
    void setUp() {
        var localQuery = new UserPageLocalQuery(userRepository, roleRepository);
        service = new UserApplicationService(
                userRepository,
                roleRepository,
                localQuery,
                loginHistoryPort,
                accountsPort,
                adminProperties,
                membershipReads,
                tenantMembershipCommand, org.mockito.Mockito.mock(MemberUserReads.class));
    }

    private User sampleUser() {
        UserProfile profile = new UserProfile("https://a.png", "Alice", "Alice Real", Gender.FEMALE, "bio");
        return User.create(ACCOUNT_ID, "alice", "alice@example.com", profile);
    }

    @Nested
    @DisplayName("updateUser")
    class Update {
        @Test
        @DisplayName("应更新")
        void shouldUpdate() {
            User user = sampleUser();
            when(userRepository.findById(USER_ID)).thenReturn(Optional.of(user));
            when(userRepository.save(user)).thenReturn(user);

            UpdateUserCommand req = new UpdateUserCommand(null, "NewNick", null, "new@example.com");

            User response = service.updateUser(USER_ID, req);

            assertEquals("NewNick", user.getProfile().getNickname());
            assertEquals("NewNick", response.getProfile().getNickname());
            assertEquals("new@example.com", user.getEmail());
        }

        @Test
        @DisplayName("缺失时应抛出")
        void shouldThrowWhenMissing() {
            when(userRepository.findById(USER_ID)).thenReturn(Optional.empty());
            AppException ex = assertThrows(NotFoundException.class,
                    () -> service.updateUser(USER_ID, new UpdateUserCommand(null, null, null, null)));
            assertEquals(UserErrorCode.USER_NOT_FOUND, ex.getErrorCode());
        }

        @Test
        @DisplayName("无变更时应保留资料")
        void shouldPreserveProfileWhenNoChanges() {
            User user = sampleUser();
            String originalNick = user.getProfile().getNickname();
            when(userRepository.findById(USER_ID)).thenReturn(Optional.of(user));
            when(userRepository.save(user)).thenReturn(user);

            service.updateUser(USER_ID, new UpdateUserCommand(null, null, null, null));

            assertEquals(originalNick, user.getProfile().getNickname());
        }
    }

    @Nested
    @DisplayName("queryUsers")
    class QueryUsers {
        @Test
        @DisplayName("应从默认租户成员批量补齐角色与在线状态")
        void shouldEnrichUserList() {
            User user = sampleUser();
            ReflectionTestUtils.setField(user, "id", USER_ID);
            Role admin = Role.create("Admin", "admin", null, 1);
            ReflectionTestUtils.setField(admin, "id", 1L);
            LocalDateTime lastLoginAt = LocalDateTime.of(2026, 5, 20, 9, 30);

            when(adminProperties.getUsername()).thenReturn("admin");
            when(userRepository.findAll(ArgumentMatchers.<Specification<User>>notNull(),
                    any(PageRequest.class)))
                    .thenReturn(new PageImpl<>(List.of(user)));
            when(membershipReads.findMemberRoleIdsByAccountIds("0", Set.of(ACCOUNT_ID)))
                    .thenReturn(Map.of(ACCOUNT_ID, Set.of(1L)));
            when(roleRepository.findAllById(Set.of(1L))).thenReturn(List.of(admin));
            when(loginHistoryPort.latestSuccessfulLogins(Set.of("alice"))).thenReturn(Map.of("alice", lastLoginAt));
            when(accountsPort.findOnlineAccountIds(null, Set.of(ACCOUNT_ID))).thenReturn(Set.of(ACCOUNT_ID));
            when(accountsPort.findBlacklists(Set.of(ACCOUNT_ID)))
                    .thenReturn(Map.of(ACCOUNT_ID, new AccountBlacklistSnapshot(300L, ACCOUNT_ID.toString())));

            Page<UserView> page = service.queryUsers(PageRequest.of(0, 10));

            UserView response = page.getContent().getFirst();
            assertEquals(ACCOUNT_ID, response.accountId());
            assertEquals(lastLoginAt, response.lastLoginAt());
            assertTrue(response.online());
            assertEquals("ONLINE", response.loginStatus());
            assertTrue(response.blacklisted());
            assertEquals(300L, response.blacklistId());
            assertEquals(1, response.roles().size());
            assertEquals("Admin", response.roles().getFirst().roleName());
        }

        @Test
        @DisplayName("应从用户列表排除管理员")
        void shouldExcludeAdminFromUserList() {
            when(adminProperties.getUsername()).thenReturn("admin");
            when(userRepository.findAll(ArgumentMatchers.<Specification<User>>notNull(),
                    any(PageRequest.class))).thenReturn(Page.empty());

            service.queryUsers(PageRequest.of(0, 10));
            service.queryUsers(new UserSearchQuery(null, null, null), PageRequest.of(0, 10));

            verify(userRepository, org.mockito.Mockito.times(2))
                    .findAll(ArgumentMatchers.<Specification<User>>notNull(),
                            any(PageRequest.class));
            verifyNoInteractions(accountsPort, loginHistoryPort, roleRepository);
        }

        @Test
        @DisplayName("无排序参数时应按最新创建时间倒序")
        void shouldApplyNewestFirstSortWhenUnsorted() {
            when(adminProperties.getUsername()).thenReturn("admin");
            when(userRepository.findAll(ArgumentMatchers.<Specification<User>>notNull(),
                    any(PageRequest.class))).thenReturn(Page.empty());

            service.queryUsers(new UserSearchQuery(null, null, null), PageRequest.of(0, 10));

            ArgumentCaptor<Pageable> pageableCaptor = ArgumentCaptor.forClass(Pageable.class);
            verify(userRepository).findAll(ArgumentMatchers.<Specification<User>>notNull(),
                    pageableCaptor.capture());
            Sort sort = pageableCaptor.getValue().getSort();
            assertEquals(Sort.Direction.DESC, sort.getOrderFor("createTime").getDirection());
            assertEquals(Sort.Direction.DESC, sort.getOrderFor("id").getDirection());
        }

        @Test
        @DisplayName("同值排序补 ID 保持跨页稳定，保留调用方显式 ID 排序和不分页条件")
        void shouldStabilizePageWhenSortMayContainTies() {
            when(adminProperties.getUsername()).thenReturn("admin");
            when(userRepository.findAll(ArgumentMatchers.<Specification<User>>notNull(),
                    any(Pageable.class))).thenReturn(Page.empty());
            var custom = PageRequest.of(1, 3, Sort.by("username"));
            var explicit = PageRequest.of(1, 3, Sort.by("id").descending());
            service.queryUsers(custom);
            service.queryUsers(explicit);
            service.queryUsers(Pageable.unpaged());
            var pages = ArgumentCaptor.forClass(Pageable.class);
            verify(userRepository, org.mockito.Mockito.times(3)).findAll(
                    ArgumentMatchers.<Specification<User>>notNull(), pages.capture());
            assertEquals(List.of(PageRequest.of(1, 3, Sort.by("username", "id")), explicit, Pageable.unpaged()),
                    pages.getAllValues());
        }

        @Test
        @DisplayName("应按当前页批量补齐手机号、在线态、黑名单、登录时间与角色，无 N+1 调用")
        void shouldEnrichPhonesWithSingleBatchCall() {
            User first = sampleUser();
            ReflectionTestUtils.setField(first, "id", USER_ID);
            User second = User.create(201L, "bob", "bob@example.com", null);
            ReflectionTestUtils.setField(second, "id", 101L);
            Role r1 = Role.create("Admin", "admin", null, 1);
            ReflectionTestUtils.setField(r1, "id", 1L);
            Role r2 = Role.create("Op", "op", null, 2);
            ReflectionTestUtils.setField(r2, "id", 2L);
            LocalDateTime aliceLogin = LocalDateTime.of(2026, 5, 20, 9, 30);

            when(adminProperties.getUsername()).thenReturn("admin");
            when(userRepository.findAll(ArgumentMatchers.<Specification<User>>notNull(),
                    any(PageRequest.class))).thenReturn(new PageImpl<>(List.of(first, second)));
            when(membershipReads.findMemberRoleIdsByAccountIds("0", Set.of(ACCOUNT_ID, 201L)))
                    .thenReturn(Map.of(ACCOUNT_ID, Set.of(1L), 201L, Set.of(2L)));
            when(loginHistoryPort.latestSuccessfulLogins(Set.of("alice", "bob")))
                    .thenReturn(Map.of("alice", aliceLogin));
            when(accountsPort.findOnlineAccountIds(null, Set.of(ACCOUNT_ID, 201L)))
                    .thenReturn(Set.of(ACCOUNT_ID));
            when(accountsPort.findBlacklists(Set.of(ACCOUNT_ID, 201L)))
                    .thenReturn(Map.of(201L, new AccountBlacklistSnapshot(301L, "201")));
            when(accountsPort.findAccounts(Set.of(ACCOUNT_ID, 201L))).thenReturn(List.of(
                    new AccountSnapshot(ACCOUNT_ID, "alice", "17708080863"),
                    new AccountSnapshot(201L, "bob", "18800000008")));
            when(roleRepository.findAllById(Set.of(1L, 2L))).thenReturn(List.of(r1, r2));

            Page<UserView> page = service.queryUsers(PageRequest.of(0, 10));

            assertEquals("17708080863", page.getContent().get(0).phone());
            assertTrue(page.getContent().get(0).online());
            assertEquals(aliceLogin, page.getContent().get(0).lastLoginAt());
            assertEquals("18800000008", page.getContent().get(1).phone());
            assertTrue(page.getContent().get(1).blacklisted());
            assertEquals(301L, page.getContent().get(1).blacklistId());
            verify(accountsPort).findAccounts(Set.of(ACCOUNT_ID, 201L));
            verify(accountsPort).findOnlineAccountIds(null, Set.of(ACCOUNT_ID, 201L));
            verify(accountsPort).findBlacklists(Set.of(ACCOUNT_ID, 201L));
            verify(loginHistoryPort).latestSuccessfulLogins(Set.of("alice", "bob"));
            verify(roleRepository).findAllById(Set.of(1L, 2L));
        }

        @Test
        @DisplayName("分页查询方法不应包裹数据库事务，避免跨服务 HTTP 占用连接池")
        void shouldNotWrapRemoteEnrichmentInTransaction() throws NoSuchMethodException {
            var pageMethod = UserApplicationService.class.getMethod("queryUsers", Pageable.class);
            var filterMethod = UserApplicationService.class.getMethod(
                    "queryUsers", UserSearchQuery.class, Pageable.class);
            assertTrue(!pageMethod.isAnnotationPresent(Transactional.class));
            assertTrue(!filterMethod.isAnnotationPresent(Transactional.class));
        }
    }

    @Nested
    @DisplayName("assignRoles")
    class AssignRoles {
        @Test
        @DisplayName("单租户下应统一委托 tenant::command 更新默认租户权威角色")
        void shouldAssignViaTenantMembershipCommand() {
            User user = sampleUser();
            when(userRepository.findById(USER_ID)).thenReturn(Optional.of(user));
            Set<Long> roleIds = Set.of(1L, 2L);

            service.assignRoles(USER_ID, roleIds);

            verify(tenantMembershipCommand).assignMemberRoles("0", ACCOUNT_ID, roleIds);
            verify(userRepository, org.mockito.Mockito.never()).save(any());
        }

        @Test
        @DisplayName("应拒绝为内置管理员分配角色")
        void shouldRejectAssigningRolesToAdmin() {
            User admin = User.create(ACCOUNT_ID, "admin", "admin@example.com", null);
            when(adminProperties.getUsername()).thenReturn("admin");
            when(userRepository.findById(USER_ID)).thenReturn(Optional.of(admin));

            AppException ex = assertThrows(AppException.class,
                    () -> service.assignRoles(USER_ID, Set.of(1L)));

            assertEquals(UserErrorCode.ADMIN_USER_PROTECTED, ex.getErrorCode());
            verifyNoInteractions(tenantMembershipCommand);
        }
    }

    @Nested
    @DisplayName("getCurrentUserByAccountId")
    class GetCurrentUser {
        @Test
        @DisplayName("应按 accountId 返回当前用户")
        void shouldReturnByAccountId() {
            User user = sampleUser();
            when(userRepository.findByAccountId(ACCOUNT_ID)).thenReturn(Optional.of(user));

            User res = service.getCurrentUserByAccountId(ACCOUNT_ID);

            assertEquals(ACCOUNT_ID, res.getAccountId());
            assertEquals("alice", res.getUsername());
        }

        @Test
        @DisplayName("缺失时应抛出 USER_NOT_FOUND")
        void shouldThrowWhenMissing() {
            when(userRepository.findByAccountId(ACCOUNT_ID)).thenReturn(Optional.empty());
            AppException ex = assertThrows(NotFoundException.class,
                    () -> service.getCurrentUserByAccountId(ACCOUNT_ID));
            assertEquals(UserErrorCode.USER_NOT_FOUND, ex.getErrorCode());
        }
    }

    @Nested
    @DisplayName("updateCurrentUserByAccountId")
    class UpdateCurrentUser {
        @Test
        @DisplayName("应按 accountId 更新当前用户档案")
        void shouldUpdateByAccountId() {
            User user = sampleUser();
            when(userRepository.findByAccountId(ACCOUNT_ID)).thenReturn(Optional.of(user));
            when(userRepository.save(user)).thenReturn(user);

            UpdateProfileCommand req = new UpdateProfileCommand(null, "NewNick", null, "new@example.com");

            User res = service.updateCurrentUserByAccountId(ACCOUNT_ID, req);

            assertEquals("NewNick", user.getProfile().getNickname());
            assertEquals("NewNick", res.getProfile().getNickname());
            assertEquals("new@example.com", user.getEmail());
        }

        @Test
        @DisplayName("缺失时应抛出 USER_NOT_FOUND")
        void shouldThrowWhenMissing() {
            when(userRepository.findByAccountId(ACCOUNT_ID)).thenReturn(Optional.empty());
            AppException ex = assertThrows(NotFoundException.class,
                    () -> service.updateCurrentUserByAccountId(ACCOUNT_ID, new UpdateProfileCommand(null, null, null, null)));
            assertEquals(UserErrorCode.USER_NOT_FOUND, ex.getErrorCode());
        }

        @Test
        @DisplayName("多租户开启时 updateUser 与 updateCurrentUserByAccountId 按租户上下文校验写守卫")
        void shouldInvokeWriteGuardWhenMultiTenantEnabled() {
            var guard = org.mockito.Mockito.mock(com.eagle.system.userrole.domain.port.RoleWriteGuard.class);
            var guarded = new UserApplicationService(
                    userRepository, roleRepository, new UserPageLocalQuery(userRepository, roleRepository),
                    loginHistoryPort, accountsPort, adminProperties,
                    membershipReads, tenantMembershipCommand,
                    org.mockito.Mockito.mock(MemberUserReads.class), guard);
            var props = new com.eagle.common.tenant.TenantProperties();
            props.setEnabled(true);
            com.eagle.common.tenant.TenantRuntime.configureForTest(props);
            try {
                User user = sampleUser();
                when(userRepository.findById(USER_ID)).thenReturn(Optional.of(user));
                when(userRepository.findByAccountId(ACCOUNT_ID)).thenReturn(Optional.of(user));
                when(userRepository.save(user)).thenReturn(user);
                when(membershipReads.findMemberRoleIdsByAccountIds("t_blue", List.of(ACCOUNT_ID)))
                        .thenReturn(Map.of(ACCOUNT_ID, Set.of(1L)));

                // 未绑定租户时自助修改个人资料不触发租户写守卫
                com.eagle.common.tenant.TenantContextHolder.clear();
                guarded.updateCurrentUserByAccountId(ACCOUNT_ID, new UpdateProfileCommand(null, "N1", null, null));
                org.mockito.Mockito.verifyNoInteractions(guard);

                // 绑定租户时 updateUser 与 updateCurrentUserByAccountId 均执行写守卫
                com.eagle.common.tenant.TenantContextHolder.runAsTenant("t_blue", () -> {
                    guarded.updateUser(USER_ID, new UpdateUserCommand(null, "N2", null, null));
                    guarded.updateCurrentUserByAccountId(ACCOUNT_ID, new UpdateProfileCommand(null, "N3", null, null));
                });
                org.mockito.Mockito.verify(guard, org.mockito.Mockito.times(2)).requireWritable();
            } finally {
                com.eagle.common.tenant.TenantContextHolder.clear();
                com.eagle.common.tenant.TenantRuntime.reset();
            }
        }
    }

    @Nested
    @DisplayName("getUserRoles")
    class GetUserRoles {
        @Test
        @DisplayName("默认租户无角色分配时应返回空列表")
        void shouldReturnEmpty() {
            User user = sampleUser();
            when(userRepository.findById(USER_ID)).thenReturn(Optional.of(user));
            when(membershipReads.findMemberRoleIdsByAccountIds("0", List.of(ACCOUNT_ID)))
                    .thenReturn(Map.of());

            List<AssignedRoleView> roles = service.getUserRoles(USER_ID);
            assertTrue(roles.isEmpty());
        }

        @Test
        @DisplayName("应从默认租户成员权威数据映射角色列表")
        void shouldMapRoles() {
            User user = sampleUser();
            when(userRepository.findById(USER_ID)).thenReturn(Optional.of(user));
            when(membershipReads.findMemberRoleIdsByAccountIds("0", List.of(ACCOUNT_ID)))
                    .thenReturn(Map.of(ACCOUNT_ID, Set.of(1L, 2L)));
            Role r1 = Role.create("Admin", "admin", null, 1);
            Role r2 = Role.create("Op", "op", null, 2);
            when(roleRepository.findAllById(Set.of(1L, 2L))).thenReturn(List.of(r1, r2));

            List<AssignedRoleView> roles = service.getUserRoles(USER_ID);

            assertEquals(2, roles.size());
            assertEquals("ENABLE", roles.get(0).status());
        }
    }
}
