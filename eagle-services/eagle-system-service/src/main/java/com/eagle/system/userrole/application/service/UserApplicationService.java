package com.eagle.system.userrole.application.service;

import com.eagle.audit.annotation.AuditLog;
import com.eagle.common.tenant.TenantContextErrorCode;
import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.common.tenant.TenantRuntime;
import com.eagle.system.tenant.command.TenantMembershipCommand;
import com.eagle.system.userrole.domain.port.MemberUserReads;
import com.eagle.system.userrole.domain.port.RoleWriteGuard;
import org.springframework.beans.factory.annotation.Autowired;
import com.eagle.system.userrole.domain.port.MembershipReads;
import com.eagle.system.userrole.application.command.UpdateProfileCommand;
import com.eagle.system.userrole.application.command.UpdateUserCommand;
import com.eagle.system.userrole.application.command.UserSearchQuery;
import com.eagle.system.userrole.application.dto.AssignedRoleView;
import com.eagle.system.userrole.application.dto.UserView;
import com.eagle.system.userrole.application.support.UserPageLocalQuery;
import com.eagle.system.userrole.domain.model.Role;
import com.eagle.system.userrole.domain.model.User;
import com.eagle.system.userrole.domain.model.enums.RoleStatus;
import com.eagle.system.userrole.domain.model.enums.UserErrorCode;
import com.eagle.system.userrole.domain.model.valueobject.UserProfile;
import com.eagle.system.userrole.domain.port.LoginHistoryPort;
import com.eagle.system.userrole.domain.repository.RoleRepository;
import com.eagle.system.userrole.domain.repository.UserRepository;
import com.eagle.system.userrole.domain.repository.UserSpecification;
import com.eagle.system.userrole.domain.repository.UserSummary;
import com.eagle.system.userrole.config.AdminProperties;
import com.eagle.system.userrole.domain.port.AccountQueryPort;
import com.eagle.system.userrole.domain.port.AccountBlacklistSnapshot;
import com.eagle.system.userrole.domain.port.AccountSnapshot;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 用户应用服务
 * <p>
 * 职责：
 * <ul>
 *   <li>管理 system 域 User 聚合根的组织档案信息</li>
 *   <li>User 的创建和删除由 auth 域通过事件驱动（AccountRegisteredEvent / AccountDeletedEvent）</li>
 *   <li>认证凭据操作（密码、锁定）由 auth 域的 AccountController 直接处理</li>
 * </ul>
 *
 * @author sunshixiong
 */
@Slf4j
@Service
public class UserApplicationService {

    private static final Sort DEFAULT_USER_SORT = Sort.by(Sort.Direction.DESC, "createTime")
            .and(Sort.by(Sort.Direction.DESC, "id"));

    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final UserPageLocalQuery userPageLocalQuery;
    private final LoginHistoryPort loginHistoryPort;
    private final AccountQueryPort accountsPort;
    private final AdminProperties adminProperties;
    private final MembershipReads membershipReads;
    private final TenantMembershipCommand tenantMembershipCommand;
    private final MemberUserReads members;
    private final RoleWriteGuard writeGuard;

    @Autowired
    public UserApplicationService(
            UserRepository userRepository,
            RoleRepository roleRepository,
            UserPageLocalQuery userPageLocalQuery,
            LoginHistoryPort loginHistoryPort,
            AccountQueryPort accountsPort,
            AdminProperties adminProperties,
            MembershipReads membershipReads,
            TenantMembershipCommand tenantMembershipCommand,
            MemberUserReads members,
            RoleWriteGuard writeGuard) {
        this.userRepository = userRepository;
        this.roleRepository = roleRepository;
        this.userPageLocalQuery = userPageLocalQuery;
        this.loginHistoryPort = loginHistoryPort;
        this.accountsPort = accountsPort;
        this.adminProperties = adminProperties;
        this.membershipReads = membershipReads;
        this.tenantMembershipCommand = tenantMembershipCommand;
        this.members = members;
        this.writeGuard = writeGuard;
    }

    UserApplicationService(
            UserRepository userRepository,
            RoleRepository roleRepository,
            UserPageLocalQuery userPageLocalQuery,
            LoginHistoryPort loginHistoryPort,
            AccountQueryPort accountsPort,
            AdminProperties adminProperties,
            MembershipReads membershipReads,
            TenantMembershipCommand tenantMembershipCommand,
            MemberUserReads members) {
        this(userRepository, roleRepository, userPageLocalQuery, loginHistoryPort, accountsPort,
                adminProperties, membershipReads, tenantMembershipCommand, members, () -> {});
    }

    /**
     * 更新用户档案信息
     */
    @AuditLog(module = "用户管理", action = "更新用户档案", logArgs = false)
    @Transactional(rollbackFor = Exception.class)
    public User updateUser(Long id, UpdateUserCommand command) {
        if (TenantRuntime.isEnabled()) {
            writeGuard.requireWritable();
        }
        User user = findUserById(id);
        if (TenantRuntime.isEnabled()) {
            ensureActiveTenantMember(user);
        }
        applyProfileFields(user, command.name(), command.nickname(),
                command.avatar(), command.email());
        return userRepository.save(user);
    }

    /**
     * 查询当前登录用户详情。
     * <p>按 token 中的 accountId 定位 system User（个人设置自助场景），
     * 避免前端传 ID 造成的 accountId/userId 混淆与越权。
     */
    @Transactional(readOnly = true)
    public User getCurrentUserByAccountId(Long accountId) {
        return findUserByAccountId(accountId);
    }

    /**
     * 更新当前登录用户档案（按 token 中的 accountId 定位）。
     */
    @AuditLog(module = "用户管理", action = "更新个人档案", logArgs = false)
    @Transactional(rollbackFor = Exception.class)
    public User updateCurrentUserByAccountId(Long accountId, UpdateProfileCommand command) {
        if (TenantRuntime.isEnabled() && TenantContextHolder.getTenantId() != null) {
            writeGuard.requireWritable();
        }
        User user = findUserByAccountId(accountId);
        applyProfileFields(user, command.name(), command.nickname(),
                command.avatar(), command.email());
        return userRepository.save(user);
    }

    /**
     * 将档案字段（姓名 / 昵称 / 头像 / 邮箱）应用到用户聚合根；null 字段保持不变。
     * 由 {@link #updateUser} 与 {@link #updateCurrentUserByAccountId} 共用。
     */
    private void applyProfileFields(User user, @Nullable String name, @Nullable String nickname,
                                    @Nullable String avatar, @Nullable String email) {
        if (nickname != null || avatar != null || name != null) {
            UserProfile newProfile = user.getProfile() != null
                    ? user.getProfile().update(name, nickname, avatar)
                    : new UserProfile(avatar, nickname, name, null, null);
            user.updateProfile(newProfile);
        }
        if (email != null) {
            user.updateContact(email);
        }
    }

    /**
     * 根据 ID 查询用户详情
     */
    @Transactional(readOnly = true)
    public User getUserById(Long id) {
        User user = findUserById(id);
        if (TenantRuntime.isEnabled()) {
            ensureActiveTenantMember(user);
        }
        return user;
    }

    /**
     * 分页查询用户列表
     *
     * <p>本地数据库查询与跨服务 HTTP 聚合拆开执行，避免远程慢响应占用数据库连接。</p>
     */
    public Page<UserView> queryUsers(Pageable pageable) {
        return queryUsersWithSpec(visibleUserSpec(), pageable);
    }

    /**
     * 条件分页查询用户列表
     *
     * <p>本地数据库查询与跨服务 HTTP 聚合拆开执行，避免远程慢响应占用数据库连接。</p>
     */
    public Page<UserView> queryUsers(UserSearchQuery query, Pageable pageable) {
        Specification<User> spec = Specification
                .where(UserSpecification.usernameLike(query.username()))
                .and(UserSpecification.emailLike(query.email()))
                .and(UserSpecification.nameLike(query.name()))
                .and(visibleUserSpec());
        return queryUsersWithSpec(spec, pageable);
    }

    private Page<UserView> queryUsersWithSpec(Specification<User> spec, Pageable pageable) {
        Pageable sortedPageable = withDefaultUserSort(pageable);
        if (!TenantRuntime.isEnabled()) {
            String defaultTenantId = TenantRuntime.getDefaultTenantId();
            return enrichUserPage(userPageLocalQuery.loadPage(
                    spec,
                    sortedPageable,
                    pageAccountIds -> membershipReads.findMemberRoleIdsByAccountIds(
                            defaultTenantId, pageAccountIds)), null);
        }
        String tenantId = requireActiveTenantId();
        Specification<User> tenantSpec = spec.and(members.active(tenantId));
        return enrichUserPage(userPageLocalQuery.loadPage(
                tenantSpec,
                sortedPageable,
                pageAccountIds -> membershipReads.findMemberRoleIdsByAccountIds(tenantId, pageAccountIds)), tenantId);
    }

    /**
     * 分页查询用户摘要（CQRS 投影）
     */
    @Transactional(readOnly = true)
    public Page<UserSummary> queryUserSummaries(Pageable pageable) {
        if (!TenantRuntime.isEnabled()) {
            return userRepository.findUserSummaries(pageable);
        }
        String tenantId = requireActiveTenantId();
        return members.summaries(tenantId, pageable);
    }

    /**
     * 分配角色（统一委托 {@code tenant::command} 更新权威角色归属 {@code TenantMember}）。
     */
    @AuditLog(module = "用户管理", action = "分配角色", logArgs = false)
    @Transactional(rollbackFor = Exception.class)
    public void assignRoles(Long id, Set<Long> roleIds) {
        User user = findUserById(id);
        ensureNotAdminUser(user);
        String tenantId = resolveTargetTenantId();
        tenantMembershipCommand.assignMemberRoles(tenantId, user.getAccountId(), roleIds);
    }

    /**
     * 获取用户已分配角色列表
     *
     * @param userId 用户 ID
     * @return 已分配角色列表
     */
    @Transactional(readOnly = true)
    public List<AssignedRoleView> getUserRoles(Long userId) {
        User user = findUserById(userId);
        Set<Long> roleIds = TenantRuntime.isEnabled()
                ? resolveMemberRoleIds(requireActiveTenantId(), user)
                : findDefaultTenantMemberRoleIds(user);
        if (roleIds.isEmpty()) {
            return List.of();
        }
        return roleRepository.findAllById(roleIds).stream()
                .map(this::toAssignedRole)
                .toList();
    }

    private Page<UserView> enrichUserPage(UserPageLocalQuery.LocalUserPage localPage, @Nullable String tenant) {
        Page<User> page = localPage.page();
        if (page.isEmpty()) {
            return page.map(UserView::of);
        }
        List<User> users = page.getContent();
        Set<Long> accountIds = new LinkedHashSet<>();
        Set<String> usernames = new LinkedHashSet<>();
        for (User user : users) {
            if (user.getAccountId() != null) {
                accountIds.add(user.getAccountId());
            }
            if (user.getUsername() != null) {
                usernames.add(user.getUsername());
            }
        }

        Map<Long, AccountSnapshot> accountsById = accountIds.isEmpty()
                ? Map.of()
                : accountsPort.findAccounts(accountIds).stream()
                        .collect(Collectors.toMap(AccountSnapshot::accountId, Function.identity(), (left, right) -> left));
        Set<Long> onlineAccountIds = accountIds.isEmpty()
                ? Set.of()
                : accountsPort.findOnlineAccountIds(tenant, accountIds);
        Map<Long, AccountBlacklistSnapshot> blacklistsByAccountId = accountIds.isEmpty()
                ? Map.of()
                : accountsPort.findBlacklists(accountIds);
        Map<String, LocalDateTime> latestLoginsByUsername = usernames.isEmpty()
                ? Map.of()
                : loginHistoryPort.latestSuccessfulLogins(usernames);
        Map<Long, Role> rolesById = localPage.rolesById();
        List<Set<Long>> roleIdsByIndex = localPage.roleIdsByIndex();

        List<UserView> enriched = new ArrayList<>(users.size());
        for (int i = 0; i < users.size(); i++) {
            User user = users.get(i);
            Long accountId = user.getAccountId();
            List<AssignedRoleView> assignedRoles = roleIdsByIndex.get(i).stream()
                    .map(rolesById::get)
                    .filter(Objects::nonNull)
                    .map(this::toAssignedRole)
                    .toList();
            AccountBlacklistSnapshot blacklist = accountId != null ? blacklistsByAccountId.get(accountId) : null;
            UserView view = UserView.of(user).withEnrichment(
                    assignedRoles,
                    latestLoginsByUsername.get(user.getUsername()),
                    accountId != null && onlineAccountIds.contains(accountId),
                    blacklist != null,
                    blacklist != null ? blacklist.id() : null);
            AccountSnapshot account = accountId != null ? accountsById.get(accountId) : null;
            enriched.add(account != null ? view.withPhone(account.phone()) : view);
        }
        return new PageImpl<>(enriched, page.getPageable(), page.getTotalElements());
    }

    private AssignedRoleView toAssignedRole(Role role) {
        return new AssignedRoleView(
                role.getId(),
                role.getRoleName(),
                role.getRoleCode(),
                // API 契约：RoleStatus.NORMAL → "ENABLE", DISABLED → "DISABLE"
                role.getStatus() == RoleStatus.NORMAL ? "ENABLE" :
                        role.getStatus() == RoleStatus.DISABLED ? "DISABLE" : null);
    }

    private User findUserById(Long id) {
        return userRepository.findById(id)
                .orElseThrow(UserErrorCode.USER_NOT_FOUND::toNotFoundException);
    }

    private User findUserByAccountId(Long accountId) {
        return userRepository.findByAccountId(accountId)
                .orElseThrow(UserErrorCode.USER_NOT_FOUND::toNotFoundException);
    }

    private Specification<User> visibleUserSpec() {
        return UserSpecification.usernameNotEqual(adminProperties.getUsername());
    }

    private Pageable withDefaultUserSort(Pageable pageable) {
        if (pageable.isUnpaged() || pageable.getSort().getOrderFor("id") != null) {
            return pageable;
        }
        return PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(),
                pageable.getSort().isSorted() ? pageable.getSort().and(Sort.by("id")) : DEFAULT_USER_SORT);
    }

    private String resolveTargetTenantId() {
        return TenantRuntime.isEnabled() ? requireActiveTenantId() : TenantRuntime.getDefaultTenantId();
    }

    private String requireActiveTenantId() {
        String tenantId = TenantContextHolder.getTenantId();
        if (tenantId == null || tenantId.isBlank()) {
            throw TenantContextErrorCode.TENANT_CONTEXT_MISSING.toForbiddenException();
        }
        return tenantId;
    }

    private void ensureActiveTenantMember(User user) {
        resolveMemberRoleIds(requireActiveTenantId(), user);
    }

    private Set<Long> findDefaultTenantMemberRoleIds(User user) {
        Long accountId = user.getAccountId();
        if (accountId == null) {
            return Set.of();
        }
        return membershipReads.findMemberRoleIdsByAccountIds(
                        TenantRuntime.getDefaultTenantId(), List.of(accountId))
                .getOrDefault(accountId, Set.of());
    }

    private Set<Long> resolveMemberRoleIds(String tenantId, User user) {
        Long accountId = user.getAccountId();
        if (accountId == null) {
            throw UserErrorCode.USER_NOT_FOUND.toNotFoundException();
        }
        Map<Long, Set<Long>> roleIdsByAccount = membershipReads.findMemberRoleIdsByAccountIds(
                tenantId, List.of(accountId));
        if (!roleIdsByAccount.containsKey(accountId)) {
            throw UserErrorCode.USER_NOT_FOUND.toNotFoundException();
        }
        return roleIdsByAccount.getOrDefault(accountId, Set.of());
    }

    private void ensureNotAdminUser(User user) {
        String adminUsername = adminProperties.getUsername();
        if (adminUsername != null && adminUsername.equalsIgnoreCase(user.getUsername())) {
            throw UserErrorCode.ADMIN_USER_PROTECTED.toDomainException();
        }
    }
}
