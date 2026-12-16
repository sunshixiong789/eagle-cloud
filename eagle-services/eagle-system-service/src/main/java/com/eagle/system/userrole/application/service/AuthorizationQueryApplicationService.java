package com.eagle.system.userrole.application.service;

import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.common.tenant.TenantRuntime;
import com.eagle.system.tenant.command.TenantMembershipCommand;
import com.eagle.system.tenant.query.TenantAuthorizationSnapshot;
import com.eagle.system.tenant.query.TenantMembershipQuery;
import com.eagle.system.userrole.application.dto.AuthorizationResult;
import com.eagle.system.userrole.domain.model.Role;
import com.eagle.system.userrole.domain.model.User;
import com.eagle.system.userrole.domain.repository.RoleRepository;
import com.eagle.system.userrole.domain.repository.UserRepository;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * 授权信息查询服务:为 auth-service 远程调用提供用户姓名、角色码及租户上下文。
 *
 * <p>单租户与多租户模式统一以 {@code tenant} 模块的 {@code TenantMember} 作为角色分配权威来源；
 * 不在类级别声明 {@code @Transactional}，以便按阶段切换默认租户与目标租户分别绑定独立的只读
 * Hibernate Session（确保 {@code @TenantId} 解析精确命中对应租户），并显式经 {@code tenant::command}
 * 刷新活跃时间。
 */
@Service
public class AuthorizationQueryApplicationService {

    private static final String SUPER_ADMIN_ROLE_CODE = "super_admin";

    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final TenantMembershipQuery tenantMembershipQuery;
    private final TenantMembershipCommand tenantMembershipCommand;
    private final @Nullable PlatformTransactionManager transactionManager;

    @Autowired
    public AuthorizationQueryApplicationService(
            UserRepository userRepository,
            RoleRepository roleRepository,
            TenantMembershipQuery tenantMembershipQuery,
            TenantMembershipCommand tenantMembershipCommand,
            Optional<PlatformTransactionManager> transactionManager) {
        this.userRepository = userRepository;
        this.roleRepository = roleRepository;
        this.tenantMembershipQuery = tenantMembershipQuery;
        this.tenantMembershipCommand = tenantMembershipCommand;
        this.transactionManager = transactionManager != null ? transactionManager.orElse(null) : null;
    }

    /**
     * 按账号 ID 查询授权信息（无显式租户参数）。
     *
     * @param accountId 认证账号 ID
     * @return 授权结果（用户缺失时为空）
     */
    public Optional<AuthorizationResult> findByAccountId(Long accountId) {
        return findByAccountId(accountId, null);
    }

    /**
     * 按账号 ID 与可选目标租户编码查询授权信息。
     *
     * @param accountId         认证账号 ID
     * @param requestedTenantId 请求指定的租户编码（{@code null} 表示按成员策略自动挑选）
     * @return 授权结果（用户缺失时为空）
     */
    public Optional<AuthorizationResult> findByAccountId(Long accountId, @Nullable String requestedTenantId) {
        return resolve(accountId, requestedTenantId, true);
    }

    /**
     * 复核已签发的租户和角色。只读取本地授权，不更新活跃时间，也不为令牌自动选择其他租户。
     * 显式租户不可用或成员已被移除时沿用租户查询的拒绝异常。
     */
    public boolean isGrantCurrent(Long accountId, @Nullable String tenantId, Collection<String> roles) {
        if (TenantRuntime.isEnabled() && tenantId == null) {
            return false;
        }
        return resolve(accountId, tenantId, false)
                .filter(current -> Objects.equals(current.tenantId(), tenantId))
                .filter(current -> current.roleCodes().containsAll(roles))
                .isPresent();
    }

    private Optional<AuthorizationResult> resolve(
            Long accountId, @Nullable String requestedTenantId, boolean touchLastActive) {
        Optional<UserProfileSnapshot> profileOpt = executeReadOnly(() ->
                userRepository.findByAccountId(accountId).map(AuthorizationQueryApplicationService::extractProfile));
        if (profileOpt.isEmpty()) {
            return Optional.empty();
        }
        UserProfileSnapshot profile = profileOpt.get();

        if (!TenantRuntime.isEnabled()) {
            String defaultTenantId = TenantRuntime.getDefaultTenantId();
            Set<Long> roleIds = tenantMembershipQuery.findMemberRoleIdsByAccountIds(
                            defaultTenantId, Set.of(accountId))
                    .getOrDefault(accountId, Set.of());
            Set<String> roleCodes = roleIds.isEmpty()
                    ? Set.of()
                    : executeReadOnly(() -> toActiveRoleCodes(roleRepository.findAllById(roleIds)));
            return Optional.of(new AuthorizationResult(profile.name(), profile.avatar(), roleCodes, null));
        }

        boolean isPlatformSuperAdmin = isPlatformSuperAdmin(accountId);
        Optional<TenantAuthorizationSnapshot> snapshotOpt = tenantMembershipQuery.resolveAuthorization(
                accountId, requestedTenantId, isPlatformSuperAdmin);
        if (snapshotOpt.isEmpty()) {
            return Optional.of(new AuthorizationResult(profile.name(), profile.avatar(), Set.of(), null));
        }

        TenantAuthorizationSnapshot snapshot = snapshotOpt.get();
        if (touchLastActive && snapshot.member()) {
            tenantMembershipCommand.touchLastActive(snapshot.tenantId(), accountId);
        }
        Set<String> roleCodes = new LinkedHashSet<>();
        if (!snapshot.roleIds().isEmpty()) {
            roleCodes.addAll(loadActiveRoleCodesInTenant(snapshot.tenantId(), snapshot.roleIds()));
        }
        if (isPlatformSuperAdmin) {
            roleCodes.add(SUPER_ADMIN_ROLE_CODE);
        }
        return Optional.of(new AuthorizationResult(
                profile.name(), profile.avatar(), Set.copyOf(roleCodes), snapshot.tenantId()));
    }

    private boolean isPlatformSuperAdmin(Long accountId) {
        String defaultTenantId = TenantRuntime.getDefaultTenantId();
        Map<Long, Set<Long>> roleMap = tenantMembershipQuery.findMemberRoleIdsByAccountIds(
                defaultTenantId, Set.of(accountId));
        Set<Long> defaultRoleIds = roleMap.get(accountId);
        if (defaultRoleIds == null || defaultRoleIds.isEmpty()) {
            return false;
        }
        Set<String> defaultRoleCodes = loadActiveRoleCodesInTenant(defaultTenantId, defaultRoleIds);
        return defaultRoleCodes.contains(SUPER_ADMIN_ROLE_CODE);
    }

    private Set<String> loadActiveRoleCodesInTenant(String tenantId, Collection<Long> roleIds) {
        if (roleIds.isEmpty()) {
            return Set.of();
        }
        return TenantContextHolder.runAsTenant(tenantId, () ->
                executeReadOnlyNewTx(() -> toActiveRoleCodes(roleRepository.findAllById(roleIds))));
    }

    private static Set<String> toActiveRoleCodes(List<Role> roles) {
        return roles.stream()
                .filter(Role::isActive)
                .map(Role::getRoleCode)
                .collect(Collectors.toSet());
    }

    private static UserProfileSnapshot extractProfile(User user) {
        String name = user.getProfile() != null ? user.getProfile().getName() : null;
        String avatar = user.getProfile() != null ? user.getProfile().getAvatar() : null;
        return new UserProfileSnapshot(name, avatar);
    }

    private <T> T executeReadOnly(Supplier<T> supplier) {
        if (transactionManager == null) {
            return supplier.get();
        }
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        tx.setReadOnly(true);
        return tx.execute(status -> supplier.get());
    }

    private <T> T executeReadOnlyNewTx(Supplier<T> supplier) {
        if (transactionManager == null) {
            return supplier.get();
        }
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        tx.setReadOnly(true);
        return tx.execute(status -> supplier.get());
    }

    private record UserProfileSnapshot(@Nullable String name, @Nullable String avatar) {
    }
}
