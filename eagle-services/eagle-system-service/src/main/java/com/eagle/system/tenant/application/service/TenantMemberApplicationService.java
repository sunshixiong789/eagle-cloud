package com.eagle.system.tenant.application.service;

import com.eagle.common.tenant.TenantIdValidator;
import com.eagle.system.tenant.application.command.AddTenantMemberCommand;
import com.eagle.system.tenant.application.command.UpdateTenantMemberRolesCommand;
import com.eagle.system.tenant.application.dto.TenantMemberView;
import com.eagle.system.tenant.domain.model.Tenant;
import com.eagle.system.tenant.domain.model.TenantMember;
import com.eagle.system.tenant.domain.model.enums.TenantErrorCode;
import com.eagle.system.tenant.domain.model.enums.TenantMemberStatus;
import com.eagle.system.tenant.domain.port.TenantRoleValidationPort;
import com.eagle.system.tenant.domain.repository.TenantMemberRepository;
import com.eagle.system.tenant.domain.repository.TenantRepository;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.Set;

/**
 * 租户成员应用服务，负责租户成员配额校验、角色分配与最后一位活跃 Owner 保护。
 */
@Service
public class TenantMemberApplicationService {

    private final TenantRepository tenantRepository;
    private final TenantMemberRepository tenantMemberRepository;
    private final @Nullable TenantRoleValidationPort tenantRoleValidationPort;

    @Autowired
    public TenantMemberApplicationService(
            TenantRepository tenantRepository,
            TenantMemberRepository tenantMemberRepository,
            Optional<TenantRoleValidationPort> tenantRoleValidationPort) {
        this.tenantRepository = tenantRepository;
        this.tenantMemberRepository = tenantMemberRepository;
        this.tenantRoleValidationPort = tenantRoleValidationPort.orElse(null);
    }

    /**
     * 分页查询指定租户下的成员列表。
     *
     * @param tenantId 租户业务编码
     * @param pageable 分页参数
     * @return 成员分页读模型
     */
    @Transactional(readOnly = true)
    public Page<TenantMemberView> listMembers(String tenantId, Pageable pageable) {
        String validTenantId = TenantIdValidator.validate(tenantId);
        findTenantOrThrow(validTenantId);
        return tenantMemberRepository.findByTenantId(validTenantId, pageable).map(TenantMemberView::of);
    }

    /**
     * 向指定租户添加成员，校验租户可用性、成员唯一性、最大成员配额及角色归属。
     *
     * @param tenantId 租户业务编码
     * @param command  添加成员命令
     * @return 新建成员读模型
     */
    @Transactional(rollbackFor = Exception.class)
    public TenantMemberView addMember(String tenantId, AddTenantMemberCommand command) {
        String validTenantId = TenantIdValidator.validate(tenantId);
        // 先锁定租户行，串行化同一租户下的配额统计、状态校验与成员新增，避免并发超卖
        Tenant tenant = findTenantForUpdateOrThrow(validTenantId);
        tenant.assertAvailable(LocalDateTime.now());

        if (tenantMemberRepository.existsByTenantIdAndAccountId(validTenantId, command.accountId())) {
            throw TenantErrorCode.TENANT_MEMBER_ALREADY_EXISTS.toConflictException();
        }
        Integer maxMembers = tenant.getMaxMembers();
        if (maxMembers != null) {
            long activeCount = tenantMemberRepository.countByTenantIdAndStatus(
                    validTenantId, TenantMemberStatus.ACTIVE);
            if (activeCount >= maxMembers) {
                throw TenantErrorCode.TENANT_MEMBER_LIMIT_EXCEEDED.toDomainException();
            }
        }

        Set<Long> roleIds = command.roleIds();
        validateRoles(validTenantId, roleIds);

        TenantMember member = TenantMember.create(validTenantId, command.accountId(), command.owner(), roleIds);
        return TenantMemberView.of(tenantMemberRepository.save(member));
    }

    /**
     * 更新租户成员的角色分配与可选 Owner 身份（禁止降级最后一名活跃 Owner）。
     *
     * @param tenantId  租户业务编码
     * @param accountId 认证账号 ID
     * @param command   更新成员角色命令
     * @return 更新后的成员读模型
     */
    @Transactional(rollbackFor = Exception.class)
    public TenantMemberView updateMemberRoles(
            String tenantId, Long accountId, UpdateTenantMemberRolesCommand command) {
        String validTenantId = TenantIdValidator.validate(tenantId);
        // 先锁定租户行再读取成员与 Owner 计数，防止并发降级/移除不同 Owner 产生写偏斜
        findTenantForUpdateOrThrow(validTenantId);

        TenantMember member = tenantMemberRepository.findByTenantIdAndAccountIdWithRoles(validTenantId, accountId)
                .orElseThrow(TenantErrorCode.TENANT_MEMBER_NOT_FOUND::toNotFoundException);

        if (Boolean.FALSE.equals(command.owner()) && member.isOwner() && member.isActive()) {
            assertHasOtherActiveOwner(validTenantId);
        }

        Set<Long> roleIds = command.roleIds();
        validateRoles(validTenantId, roleIds);

        if (Boolean.TRUE.equals(command.owner())) {
            member.promoteToOwner();
        } else if (Boolean.FALSE.equals(command.owner())) {
            member.demoteOwner();
        }
        member.assignRoles(roleIds);
        return TenantMemberView.of(tenantMemberRepository.save(member));
    }

    /**
     * 将指定账号移出当前租户（禁止移除最后一名活跃 Owner）。
     *
     * @param tenantId  租户业务编码
     * @param accountId 认证账号 ID
     */
    @Transactional(rollbackFor = Exception.class)
    public void removeMember(String tenantId, Long accountId) {
        String validTenantId = TenantIdValidator.validate(tenantId);
        findTenantForUpdateOrThrow(validTenantId);

        TenantMember member = tenantMemberRepository.findByTenantIdAndAccountId(validTenantId, accountId)
                .orElseThrow(TenantErrorCode.TENANT_MEMBER_NOT_FOUND::toNotFoundException);

        if (member.isOwner() && member.isActive()) {
            assertHasOtherActiveOwner(validTenantId);
        }
        tenantMemberRepository.delete(member);
    }

    private Tenant findTenantOrThrow(String validTenantId) {
        return tenantRepository.findByTenantId(validTenantId)
                .orElseThrow(TenantErrorCode.TENANT_NOT_FOUND::toNotFoundException);
    }

    private Tenant findTenantForUpdateOrThrow(String validTenantId) {
        return tenantRepository.findByTenantIdForUpdate(validTenantId)
                .orElseThrow(TenantErrorCode.TENANT_NOT_FOUND::toNotFoundException);
    }

    private void assertHasOtherActiveOwner(String validTenantId) {
        long activeOwners = tenantMemberRepository.countByTenantIdAndOwnerTrueAndStatus(
                validTenantId, TenantMemberStatus.ACTIVE);
        if (activeOwners <= 1) {
            throw TenantErrorCode.TENANT_LAST_OWNER_PROTECTED.toDomainException();
        }
    }

    private void validateRoles(String validTenantId, Set<Long> roleIds) {
        if (roleIds.size() > TenantMember.MAX_ROLES_PER_MEMBER) {
            throw TenantErrorCode.TENANT_MEMBER_LIMIT_EXCEEDED.toDomainException();
        }
        if (!roleIds.isEmpty() && tenantRoleValidationPort != null) {
            tenantRoleValidationPort.validateRolesForTenant(validTenantId, roleIds);
        }
    }
}
