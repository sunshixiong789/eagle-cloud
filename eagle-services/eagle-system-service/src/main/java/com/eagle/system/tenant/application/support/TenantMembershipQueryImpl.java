package com.eagle.system.tenant.application.support;

import com.eagle.common.tenant.TenantIdValidator;
import com.eagle.system.tenant.domain.model.Tenant;
import com.eagle.system.tenant.domain.model.TenantMember;
import com.eagle.system.tenant.domain.model.enums.TenantErrorCode;
import com.eagle.system.tenant.domain.model.enums.TenantMemberStatus;
import com.eagle.system.tenant.domain.model.enums.TenantStatus;
import com.eagle.system.tenant.domain.repository.TenantMemberRepository;
import com.eagle.system.tenant.domain.repository.TenantRepository;
import com.eagle.system.tenant.query.TenantAuthorizationSnapshot;
import com.eagle.system.tenant.query.TenantMembershipQuery;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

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
 * {@link TenantMembershipQuery} 的模块内只读实现。
 *
 * <p>严格保持纯只读查询职责，不产生任何数据库写副作用；成员写入与活跃时间刷新统一由
 * {@link TenantMembershipCommandImpl} 承担。
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class TenantMembershipQueryImpl implements TenantMembershipQuery {

    @Override
    public ActiveAccounts activeAccounts(String tenantId, @Nullable Long roleId) {
        String target = TenantIdValidator.validate(tenantId);
        return (cb, query, accountId) -> {
            var subquery = query.subquery(Integer.class);
            var member = subquery.from(TenantMember.class);
            var active = cb.and(cb.equal(member.get("tenantId"), target),
                    cb.equal(member.get("status"), TenantMemberStatus.ACTIVE),
                    cb.equal(member.get("accountId"), accountId));
            if (roleId != null) {
                active = cb.and(active, cb.equal(member.joinSet("roleIds"), roleId));
            }
            return cb.exists(subquery.select(cb.literal(1)).where(active));
        };
    }

    private final TenantRepository tenantRepository;
    private final TenantMemberRepository tenantMemberRepository;

    @Override
    public Optional<TenantAuthorizationSnapshot> resolveAuthorization(
            Long accountId,
            @Nullable String requestedTenantId,
            boolean isPlatformSuperAdmin) {
        LocalDateTime now = LocalDateTime.now();
        if (requestedTenantId != null) {
            return Optional.of(resolveExplicitTenant(accountId, requestedTenantId, isPlatformSuperAdmin, now));
        }
        return resolveDefaultOrRecentTenant(accountId, now, null);
    }

    @Override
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
        return new TenantAuthorizationSnapshot(validTenantId, Set.copyOf(member.getRoleIds()), true);
    }

    @Override
    public Optional<TenantAuthorizationSnapshot> resolvePreferred(Long accountId, String preferred) {
        return resolveDefaultOrRecentTenant(accountId, LocalDateTime.now(), preferred);
    }

    private Optional<TenantAuthorizationSnapshot> resolveDefaultOrRecentTenant(
            Long accountId, LocalDateTime now, @Nullable String preferred) {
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
                .min(java.util.Comparator.comparing((TenantMember member) -> !member.getTenantId().equals(preferred))
                        .thenComparing(TenantMembershipOrdering.priorityComparator()));

        if (selected.isEmpty()) {
            return Optional.empty();
        }
        TenantMember member = selected.get();
        return Optional.of(new TenantAuthorizationSnapshot(
                member.getTenantId(), Set.copyOf(member.getRoleIds()), true));
    }

    @Override
    public boolean isRoleReferenced(String tenantId, Long roleId) {
        return tenantMemberRepository.referencesRole(TenantIdValidator.validate(tenantId), roleId);
    }
}
