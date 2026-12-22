package com.eagle.system.tenant.application.support;

import com.eagle.common.tenant.TenantIdValidator;
import com.eagle.common.tenant.TenantRuntime;
import com.eagle.system.tenant.command.TenantMembershipCommand;
import com.eagle.system.tenant.domain.model.Tenant;
import com.eagle.system.tenant.domain.model.TenantMember;
import com.eagle.system.tenant.domain.model.enums.TenantErrorCode;
import com.eagle.system.tenant.domain.model.enums.TenantMemberStatus;
import com.eagle.system.tenant.domain.port.TenantAccountLifecyclePort;
import com.eagle.system.tenant.domain.port.TenantRoleValidationPort;
import com.eagle.system.tenant.domain.repository.TenantMemberRepository;
import com.eagle.system.tenant.domain.repository.TenantRepository;
import lombok.extern.slf4j.Slf4j;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

/**
 * {@link TenantMembershipCommand} 的模块内实现。
 *
 * <p>集中承担来自 {@code userrole} 等模块的租户成员状态变更、角色分配校验与最近活跃时间刷新，
 * 避免写操作混入只读查询契约 {@code tenant::query}。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TenantMembershipCommandImpl implements TenantMembershipCommand {

    private static final long LAST_ACTIVE_THROTTLE_MINUTES = 1L;

    private final TenantRepository tenantRepository;
    private final TenantMemberRepository tenantMemberRepository;
    private final TenantRoleValidationPort tenantRoleValidationPort;
    private final TenantAccountLifecyclePort accountLifecycle;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void ensureDefaultTenantExists() {
        String defaultTenantId = TenantRuntime.getDefaultTenantId();
        if (tenantRepository.existsByTenantId(defaultTenantId)) {
            return;
        }
        tenantRepository.insertDefaultIfAbsent(defaultTenantId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void syncDefaultTenantMembership(Long accountId, Set<Long> roleIds, boolean owner) {
        accountLifecycle.lockForMembership(accountId);
        String defaultTenantId = TenantRuntime.getDefaultTenantId();
        Tenant tenant = tenantRepository.findByTenantIdForUpdate(defaultTenantId).orElseGet(() -> {
            tenantRepository.insertDefaultIfAbsent(defaultTenantId);
            return tenantRepository.findByTenantIdForUpdate(defaultTenantId).orElseThrow();
        });
        roleIds = validateRoleIds(defaultTenantId, roleIds);
        TenantMember member = tenantMemberRepository.findByTenantIdAndAccountIdWithRoles(defaultTenantId, accountId)
                .orElse(null);
        if (member == null) {
            tenant.assertAvailable(LocalDateTime.now());
            tenant.assertMemberSlotAvailable(() -> tenantMemberRepository.countByTenantIdAndStatus(
                    defaultTenantId, TenantMemberStatus.ACTIVE));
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
    public void assignMemberRoles(String tenantId, Long accountId, Set<Long> roleIds) {
        String validTenantId = TenantIdValidator.validate(tenantId);
        if (!TenantRuntime.isEnabled() && TenantRuntime.getDefaultTenantId().equals(validTenantId)) {
            syncDefaultTenantMembership(accountId, roleIds, false);
            return;
        }
        tenantRepository.findByTenantIdForUpdate(validTenantId)
                .orElseThrow(TenantErrorCode.TENANT_NOT_FOUND::toNotFoundException).assertAvailable(LocalDateTime.now());
        TenantMember member = tenantMemberRepository.findByTenantIdAndAccountIdWithRoles(validTenantId, accountId)
                .orElseThrow(TenantErrorCode.TENANT_MEMBER_NOT_FOUND::toNotFoundException);
        member.assignRoles(validateRoleIds(validTenantId, roleIds));
        tenantMemberRepository.save(member);
    }

    private Set<Long> validateRoleIds(String validTenantId, Set<Long> roleIds) {
        Set<Long> normalized = roleIds == null ? Set.of() : Set.copyOf(roleIds);
        if (normalized.size() > TenantMember.MAX_ROLES_PER_MEMBER) {
            throw TenantErrorCode.TENANT_MEMBER_LIMIT_EXCEEDED.toDomainException();
        }
        if (!normalized.isEmpty()) {
            tenantRoleValidationPort.validateRolesForTenant(validTenantId, normalized);
        }
        return normalized;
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
    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public void touchLastActive(String tenantId, Long accountId) {
        String validTenantId = TenantIdValidator.validate(tenantId);
        TenantMember member = tenantMemberRepository.findByTenantIdAndAccountId(validTenantId, accountId)
                .orElse(null);
        if (member == null || !member.isActive()) {
            return;
        }
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime lastActiveAt = member.getLastActiveAt();
        // 仅节流仍排在首位的成员，跨租户切回不能被上次写入时间挡住。
        if (lastActiveAt != null && !lastActiveAt.isBefore(now.minusMinutes(LAST_ACTIVE_THROTTLE_MINUTES))
                && tenantMemberRepository.findByAccountIdAndStatusWithRoles(accountId, TenantMemberStatus.ACTIVE)
                .stream().min(TenantMembershipOrdering.priorityComparator())
                .map(latest -> validTenantId.equals(latest.getTenantId())).orElse(true)) {
            return;
        }
        member.touchLastActive(now);
        tenantMemberRepository.save(member);
    }
}
