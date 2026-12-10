package com.eagle.system.tenant.application.support;

import com.eagle.common.tenant.TenantIdValidator;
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
import com.eagle.system.tenant.query.TenantMembershipQuery;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * {@link TenantMembershipQuery} 的模块内实现。
 *
 * <p>位于 {@code application.support} 以便承担跨模块 OHS 查询与轻量状态维护，
 * 并通过独立的 {@code REQUIRES_NEW} 事务安全刷新 {@code lastActiveAt}，避免污染外层只读事务。
 */
@Slf4j
@Service
public class TenantMembershipQueryImpl implements TenantMembershipQuery {

    private static final long LAST_ACTIVE_THROTTLE_MINUTES = 1L;

    private final TenantRepository tenantRepository;
    private final TenantMemberRepository tenantMemberRepository;
    private final @Nullable TenantRoleValidationPort tenantRoleValidationPort;
    private final @Nullable PlatformTransactionManager transactionManager;

    @Autowired
    public TenantMembershipQueryImpl(
            TenantRepository tenantRepository,
            TenantMemberRepository tenantMemberRepository,
            Optional<TenantRoleValidationPort> tenantRoleValidationPort,
            Optional<PlatformTransactionManager> transactionManager) {
        this.tenantRepository = tenantRepository;
        this.tenantMemberRepository = tenantMemberRepository;
        this.tenantRoleValidationPort = tenantRoleValidationPort.orElse(null);
        this.transactionManager = transactionManager.orElse(null);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<TenantAuthorizationSnapshot> resolveAuthorization(
            Long accountId,
            @Nullable String requestedTenantId,
            boolean isPlatformSuperAdmin) {
        LocalDateTime now = LocalDateTime.now();
        if (requestedTenantId != null) {
            return Optional.of(resolveExplicitTenant(accountId, requestedTenantId, isPlatformSuperAdmin, now));
        }
        return resolveDefaultOrRecentTenant(accountId, now);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void ensureDefaultTenantExists() {
        String defaultTenantId = TenantRuntime.getDefaultTenantId();
        if (tenantRepository.existsByTenantId(defaultTenantId)) {
            return;
        }
        tenantRepository.save(Tenant.createDefault(defaultTenantId, "默认租户"));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void syncDefaultTenantMembership(Long accountId, Set<Long> roleIds, boolean owner) {
        ensureDefaultTenantExists();
        String defaultTenantId = TenantRuntime.getDefaultTenantId();
        TenantMember member = tenantMemberRepository.findByTenantIdAndAccountIdWithRoles(defaultTenantId, accountId)
                .orElse(null);
        if (member == null) {
            tenantMemberRepository.save(TenantMember.create(defaultTenantId, accountId, owner, roleIds));
            return;
        }
        if (owner && !member.isOwner()) {
            member.promoteToOwner();
        }
        member.assignRoles(roleIds);
        tenantMemberRepository.save(member);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void removeAllMembershipsForAccount(Long accountId) {
        // 先标量查询关联租户并按字典序升序锁定，避免多租户并发互锁死锁，也避免提前将旧成员实体装入一级缓存
        List<String> tenantIds = tenantMemberRepository.findDistinctTenantIdsByAccountId(accountId);
        if (tenantIds.isEmpty()) {
            return;
        }
        List<String> sortedTenantIds = tenantIds.stream()
                .distinct()
                .sorted()
                .toList();
        for (String tenantId : sortedTenantIds) {
            boolean tenantExists = tenantRepository.findByTenantIdForUpdate(tenantId).isPresent();
            TenantMember member = tenantMemberRepository.findByTenantIdAndAccountId(tenantId, accountId)
                    .orElse(null);
            if (member == null) {
                continue;
            }
            boolean wasActiveOwner = member.isOwner() && member.isActive();
            tenantMemberRepository.delete(member);
            tenantMemberRepository.flush();
            if (tenantExists && wasActiveOwner) {
                long remainingActiveOwners = tenantMemberRepository.countByTenantIdAndOwnerTrueAndStatus(
                        tenantId, TenantMemberStatus.ACTIVE);
                if (remainingActiveOwners == 0) {
                    // 账号注销为终态事件：不自动提权普通成员，允许租户进入无 Owner 待接管状态并告警通知平台管理员
                    log.warn("账号注销移除了租户唯一活跃所有者，租户已进入无 Owner 待接管状态，请平台管理员及时指定新所有者: "
                            + "tenantId={}, deletedAccountId={}", tenantId, accountId);
                }
            }
        }
    }

    @Override
    @Transactional(readOnly = true)
    public Set<Long> findMemberAccountIds(String tenantId) {
        String validTenantId = TenantIdValidator.validate(tenantId);
        return Set.copyOf(tenantMemberRepository.findAccountIdsByTenantIdAndStatus(
                validTenantId, TenantMemberStatus.ACTIVE));
    }

    @Override
    @Transactional(readOnly = true)
    public Map<Long, Set<Long>> findMemberRoleIdsByAccountIds(String tenantId, Collection<Long> accountIds) {
        String validTenantId = TenantIdValidator.validate(tenantId);
        if (accountIds.isEmpty()) {
            return Map.of();
        }
        List<TenantMember> members = tenantMemberRepository.findByTenantIdAndAccountIdInAndStatusWithRoles(
                validTenantId, accountIds, TenantMemberStatus.ACTIVE);
        Map<Long, Set<Long>> result = new LinkedHashMap<>(members.size());
        for (TenantMember member : members) {
            result.put(member.getAccountId(), Set.copyOf(member.getRoleIds()));
        }
        return Map.copyOf(result);
    }

    @Override
    @Transactional(readOnly = true)
    public Set<Long> findMemberAccountIdsByRoleId(String tenantId, Long roleId) {
        String validTenantId = TenantIdValidator.validate(tenantId);
        return Set.copyOf(tenantMemberRepository.findAccountIdsByTenantIdAndStatusAndRoleId(
                validTenantId, TenantMemberStatus.ACTIVE, roleId));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void assignMemberRoles(String tenantId, Long accountId, Set<Long> roleIds) {
        String validTenantId = TenantIdValidator.validate(tenantId);
        TenantMember member = tenantMemberRepository.findByTenantIdAndAccountIdWithRoles(validTenantId, accountId)
                .orElseThrow(TenantErrorCode.TENANT_MEMBER_NOT_FOUND::toNotFoundException);
        Set<Long> normalized = roleIds == null ? Set.of() : Set.copyOf(roleIds);
        if (normalized.size() > TenantMember.MAX_ROLES_PER_MEMBER) {
            throw TenantErrorCode.TENANT_MEMBER_LIMIT_EXCEEDED.toDomainException();
        }
        if (!normalized.isEmpty() && tenantRoleValidationPort != null) {
            tenantRoleValidationPort.validateRolesForTenant(validTenantId, normalized);
        }
        member.assignRoles(normalized);
        tenantMemberRepository.save(member);
    }

    @Override
    @Transactional(readOnly = true)
    public List<String> findAllActiveTenantIds() {
        LocalDateTime now = LocalDateTime.now();
        return tenantRepository.findByStatus(TenantStatus.ACTIVE).stream()
                .filter(tenant -> tenant.isAvailable(now))
                .map(Tenant::getTenantId)
                .toList();
    }

    private TenantAuthorizationSnapshot resolveExplicitTenant(
            Long accountId,
            String requestedTenantId,
            boolean isPlatformSuperAdmin,
            LocalDateTime now) {
        String validTenantId = TenantIdValidator.validate(requestedTenantId);
        Tenant tenant = tenantRepository.findByTenantId(validTenantId)
                .orElseThrow(TenantErrorCode.TENANT_NOT_FOUND::toNotFoundException);
        tenant.assertAvailable(now);

        TenantMember member = tenantMemberRepository.findByTenantIdAndAccountIdWithRoles(validTenantId, accountId)
                .orElse(null);
        if (member == null) {
            if (isPlatformSuperAdmin) {
                return new TenantAuthorizationSnapshot(validTenantId, Set.of(), false);
            }
            throw TenantErrorCode.TENANT_ACCESS_DENIED.toForbiddenException();
        }
        if (!member.isActive()) {
            if (isPlatformSuperAdmin) {
                return new TenantAuthorizationSnapshot(validTenantId, Set.of(), false);
            }
            throw TenantErrorCode.TENANT_MEMBER_DISABLED.toForbiddenException();
        }
        touchLastActiveIfNeeded(member, now);
        return new TenantAuthorizationSnapshot(validTenantId, Set.copyOf(member.getRoleIds()), true);
    }

    private Optional<TenantAuthorizationSnapshot> resolveDefaultOrRecentTenant(Long accountId, LocalDateTime now) {
        List<TenantMember> activeMembers = tenantMemberRepository.findByAccountIdAndStatusWithRoles(
                accountId, TenantMemberStatus.ACTIVE);
        if (activeMembers.isEmpty()) {
            return Optional.empty();
        }
        Set<String> tenantIds = activeMembers.stream()
                .map(TenantMember::getTenantId)
                .collect(Collectors.toSet());
        Map<String, Tenant> tenantById = tenantRepository.findByTenantIdIn(tenantIds).stream()
                .collect(Collectors.toMap(Tenant::getTenantId, Function.identity(), (a, b) -> a));

        Optional<TenantMember> selected = activeMembers.stream()
                .filter(member -> {
                    Tenant tenant = tenantById.get(member.getTenantId());
                    return tenant != null && tenant.isAvailable(now);
                })
                .min(TenantMembershipOrdering.priorityComparator());

        if (selected.isEmpty()) {
            return Optional.empty();
        }
        TenantMember member = selected.get();
        touchLastActiveIfNeeded(member, now);
        return Optional.of(new TenantAuthorizationSnapshot(
                member.getTenantId(), Set.copyOf(member.getRoleIds()), true));
    }

    private void touchLastActiveIfNeeded(TenantMember member, LocalDateTime now) {
        LocalDateTime lastActiveAt = member.getLastActiveAt();
        if (lastActiveAt != null && !lastActiveAt.isBefore(now.minusMinutes(LAST_ACTIVE_THROTTLE_MINUTES))) {
            return;
        }
        member.touchLastActive(now);
        if (transactionManager != null) {
            TransactionTemplate tx = new TransactionTemplate(transactionManager);
            tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            tx.executeWithoutResult(status -> tenantMemberRepository.save(member));
        } else {
            tenantMemberRepository.save(member);
        }
    }
}
