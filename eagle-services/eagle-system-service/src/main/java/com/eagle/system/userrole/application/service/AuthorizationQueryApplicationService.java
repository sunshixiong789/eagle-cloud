package com.eagle.system.userrole.application.service;

import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.common.tenant.TenantRuntime;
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
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * 授权信息查询服务:为 auth-service 远程调用提供用户姓名、角色码及租户上下文。
 *
 * <p>不在类级别声明 {@code @Transactional}，以便在多租户开启时按阶段切换到默认租户与目标租户
 * 分别绑定独立的只读 Hibernate Session（确保 {@code @TenantId} 解析精确命中对应租户）。
 */
@Service
public class AuthorizationQueryApplicationService {

    private static final String SUPER_ADMIN_ROLE_CODE = "super_admin";

    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final TenantMembershipQuery tenantMembershipQuery;
    private final @Nullable PlatformTransactionManager transactionManager;

    @Autowired
    public AuthorizationQueryApplicationService(
            UserRepository userRepository,
            RoleRepository roleRepository,
            TenantMembershipQuery tenantMembershipQuery,
            Optional<PlatformTransactionManager> transactionManager) {
        this.userRepository = userRepository;
        this.roleRepository = roleRepository;
        this.tenantMembershipQuery = tenantMembershipQuery;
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
        if (!TenantRuntime.isEnabled()) {
            return executeReadOnly(() -> userRepository.findByAccountId(accountId).map(this::toSingleTenantResult));
        }

        Optional<UserProfileSnapshot> profileOpt = executeReadOnly(() ->
                userRepository.findByAccountId(accountId).map(AuthorizationQueryApplicationService::extractProfile));
        if (profileOpt.isEmpty()) {
            return Optional.empty();
        }
        UserProfileSnapshot profile = profileOpt.get();

        boolean isPlatformSuperAdmin = isPlatformSuperAdmin(accountId);
        Optional<TenantAuthorizationSnapshot> snapshotOpt = tenantMembershipQuery.resolveAuthorization(
                accountId, requestedTenantId, isPlatformSuperAdmin);
        if (snapshotOpt.isEmpty()) {
            return Optional.of(new AuthorizationResult(profile.name(), profile.avatar(), Set.of(), null));
        }

        TenantAuthorizationSnapshot snapshot = snapshotOpt.get();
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

    private AuthorizationResult toSingleTenantResult(User user) {
        UserProfileSnapshot profile = extractProfile(user);
        Set<String> roleCodes = Set.of();
        if (!user.getRoleIds().isEmpty()) {
            roleCodes = toActiveRoleCodes(roleRepository.findAllById(user.getRoleIds()));
        }
        return new AuthorizationResult(profile.name(), profile.avatar(), roleCodes, null);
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
