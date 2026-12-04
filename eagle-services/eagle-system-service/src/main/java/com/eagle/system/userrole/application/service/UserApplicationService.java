package com.eagle.system.userrole.application.service;

import com.eagle.audit.annotation.AuditLog;
import com.eagle.system.userrole.application.mapper.UserMapper;
import com.eagle.system.userrole.domain.model.Role;
import com.eagle.system.userrole.domain.model.User;
import com.eagle.system.userrole.domain.model.enums.RoleStatus;
import com.eagle.system.userrole.domain.model.enums.UserErrorCode;
import com.eagle.system.userrole.domain.model.valueobject.UserProfile;
import com.eagle.system.log.application.query.LogQueries;
import com.eagle.system.userrole.domain.repository.RoleRepository;
import com.eagle.system.userrole.domain.repository.UserRepository;
import com.eagle.system.userrole.domain.repository.UserSpecification;
import com.eagle.system.userrole.domain.repository.UserSummary;
import com.eagle.system.userrole.domain.service.RoleValidationService;
import com.eagle.system.userrole.infrastructure.config.AdminProperties;
import com.eagle.system.userrole.domain.port.AccountQueryPort;
import com.eagle.system.userrole.domain.port.AccountBlacklistSnapshot;
import com.eagle.system.userrole.domain.port.AccountSnapshot;
import com.eagle.system.userrole.interfaces.dto.request.UpdateProfileRequest;
import com.eagle.system.userrole.interfaces.dto.request.UpdateUserRequest;
import com.eagle.system.userrole.interfaces.dto.request.UserQueryRequest;
import com.eagle.system.userrole.interfaces.dto.response.AssignedRoleResponse;
import com.eagle.system.userrole.interfaces.dto.response.UserResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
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
@RequiredArgsConstructor
public class UserApplicationService {

    private static final Sort DEFAULT_USER_SORT = Sort.by(Sort.Direction.DESC, "createTime")
            .and(Sort.by(Sort.Direction.DESC, "id"));

    private final UserRepository userRepository;
    private final UserMapper userMapper;
    private final RoleValidationService roleValidationService;
    private final RoleRepository roleRepository;
    private final LogQueries logQueries;
    private final AccountQueryPort accountsPort;
    private final AdminProperties adminProperties;

    /**
     * 更新用户档案信息
     */
    @AuditLog(module = "用户管理", action = "更新用户档案")
    @Transactional(rollbackFor = Exception.class)
    public UserResponse updateUser(Long id, UpdateUserRequest request) {
        User user = findUserById(id);
        applyProfileFields(user, request.name(), request.nickname(),
                request.avatar(), request.email());
        return userMapper.toResponse(userRepository.save(user));
    }

    /**
     * 查询当前登录用户详情。
     * <p>按 token 中的 accountId 定位 system User（个人设置自助场景），
     * 避免前端传 ID 造成的 accountId/userId 混淆与越权。
     */
    @Transactional(readOnly = true)
    public UserResponse getCurrentUserByAccountId(Long accountId) {
        return userMapper.toResponse(findUserByAccountId(accountId));
    }

    /**
     * 更新当前登录用户档案（按 token 中的 accountId 定位）。
     */
    @AuditLog(module = "用户管理", action = "更新个人档案")
    @Transactional(rollbackFor = Exception.class)
    public UserResponse updateCurrentUserByAccountId(Long accountId, UpdateProfileRequest request) {
        User user = findUserByAccountId(accountId);
        applyProfileFields(user, request.name(), request.nickname(),
                request.avatar(), request.email());
        return userMapper.toResponse(userRepository.save(user));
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
    public UserResponse getUserById(Long id) {
        return userMapper.toResponse(findUserById(id));
    }

    /**
     * 分页查询用户列表
     */
    @Transactional(readOnly = true)
    public Page<UserResponse> queryUsers(Pageable pageable) {
        return enrichUserPage(userRepository.findAll(visibleUserSpec(), withDefaultUserSort(pageable)));
    }

    /**
     * 条件分页查询用户列表
     */
    @Transactional(readOnly = true)
    public Page<UserResponse> queryUsers(UserQueryRequest request, Pageable pageable) {
        Specification<User> spec = Specification
                .where(UserSpecification.usernameLike(request.username()))
                .and(UserSpecification.emailLike(request.email()))
                .and(UserSpecification.nameLike(request.name()))
                .and(visibleUserSpec());
        return enrichUserPage(userRepository.findAll(spec, withDefaultUserSort(pageable)));
    }

    /**
     * 分页查询用户摘要（CQRS 投影）
     */
    @Transactional(readOnly = true)
    public Page<UserSummary> queryUserSummaries(Pageable pageable) {
        return userRepository.findUserSummaries(pageable);
    }

    /**
     * 分配角色
     */
    @AuditLog(module = "用户管理", action = "分配角色")
    @Transactional(rollbackFor = Exception.class)
    public void assignRoles(Long id, Set<Long> roleIds) {
        User user = findUserById(id);
        ensureNotAdminUser(user);
        roleValidationService.validateRoles(roleIds);
        user.assignRoles(roleIds);
        userRepository.save(user);
    }

    /**
     * 获取用户已分配角色列表
     *
     * @param userId 用户 ID
     * @return 已分配角色列表
     */
    @Transactional(readOnly = true)
    public List<AssignedRoleResponse> getUserRoles(Long userId) {
        User user = findUserById(userId);
        return getAssignedRoles(user);
    }

    private Page<UserResponse> enrichUserPage(Page<User> page) {
        if (page.isEmpty()) {
            return page.map(userMapper::toResponse);
        }
        List<User> users = page.getContent();
        Set<Long> accountIds = new LinkedHashSet<>();
        Set<String> usernames = new LinkedHashSet<>();
        Set<Long> allRoleIds = new LinkedHashSet<>();
        for (User user : users) {
            if (user.getAccountId() != null) {
                accountIds.add(user.getAccountId());
            }
            if (user.getUsername() != null) {
                usernames.add(user.getUsername());
            }
            allRoleIds.addAll(user.getRoleIds());
        }

        Map<Long, AccountSnapshot> accountsById = accountIds.isEmpty()
                ? Map.of()
                : accountsPort.findAccounts(accountIds).stream()
                        .collect(Collectors.toMap(AccountSnapshot::accountId, Function.identity(), (left, right) -> left));
        Set<Long> onlineAccountIds = accountIds.isEmpty()
                ? Set.of()
                : accountsPort.findOnlineAccountIds(accountIds);
        Map<Long, AccountBlacklistSnapshot> blacklistsByAccountId = accountIds.isEmpty()
                ? Map.of()
                : accountsPort.findBlacklists(accountIds);
        Map<String, LocalDateTime> latestLoginsByUsername = usernames.isEmpty()
                ? Map.of()
                : logQueries.latestSuccessfulLogins(usernames);
        Map<Long, Role> rolesById = loadRolesById(allRoleIds);

        return page.map(user -> {
            Long accountId = user.getAccountId();
            List<AssignedRoleResponse> assignedRoles = user.getRoleIds().stream()
                    .map(rolesById::get)
                    .filter(Objects::nonNull)
                    .map(this::toAssignedRole)
                    .toList();
            AccountBlacklistSnapshot blacklist = accountId != null ? blacklistsByAccountId.get(accountId) : null;
            UserResponse response = userMapper.toResponse(user).withEnrichment(
                    assignedRoles,
                    latestLoginsByUsername.get(user.getUsername()),
                    accountId != null && onlineAccountIds.contains(accountId),
                    blacklist != null,
                    blacklist != null ? blacklist.id() : null);
            AccountSnapshot account = accountId != null ? accountsById.get(accountId) : null;
            return account != null ? response.withPhone(account.phone()) : response;
        });
    }

    private Map<Long, Role> loadRolesById(Set<Long> roleIds) {
        if (roleIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, Role> result = new LinkedHashMap<>();
        for (Role role : roleRepository.findAllById(roleIds)) {
            if (role.getId() != null) {
                result.putIfAbsent(role.getId(), role);
            }
        }
        return result;
    }

    private List<AssignedRoleResponse> getAssignedRoles(User user) {
        Set<Long> roleIds = user.getRoleIds();
        if (roleIds.isEmpty()) {
            return List.of();
        }
        return roleRepository.findAllById(roleIds).stream()
                .map(this::toAssignedRole)
                .toList();
    }

    private AssignedRoleResponse toAssignedRole(Role role) {
        return new AssignedRoleResponse(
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
        if (pageable.isUnpaged() || pageable.getSort().isSorted()) {
            return pageable;
        }
        return PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(), DEFAULT_USER_SORT);
    }

    private void ensureNotAdminUser(User user) {
        String adminUsername = adminProperties.getUsername();
        if (adminUsername != null && adminUsername.equalsIgnoreCase(user.getUsername())) {
            throw UserErrorCode.ADMIN_USER_PROTECTED.toDomainException();
        }
    }
}
