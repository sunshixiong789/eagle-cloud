package com.eagle.system.tenant.application.service;

import com.eagle.common.tenant.TenantIdValidator;
import com.eagle.system.tenant.application.command.CreateTenantCommand;
import com.eagle.system.tenant.application.command.UpdateTenantCommand;
import com.eagle.system.tenant.application.dto.TenantView;
import com.eagle.system.tenant.application.support.TenantMembershipOrdering;
import com.eagle.system.tenant.domain.model.Tenant;
import com.eagle.system.tenant.domain.model.TenantMember;
import com.eagle.system.tenant.domain.model.enums.TenantErrorCode;
import com.eagle.system.tenant.domain.model.enums.TenantMemberStatus;
import com.eagle.system.tenant.domain.repository.TenantMemberRepository;
import com.eagle.system.tenant.domain.repository.TenantRepository;
import com.eagle.system.tenant.query.TenantOptionView;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 租户管理应用服务，负责租户主数据生命周期维护与当前用户可用租户列表查询。
 */
@Service
@RequiredArgsConstructor
public class TenantApplicationService {

    private final TenantRepository tenantRepository;
    private final TenantMemberRepository tenantMemberRepository;

    /**
     * 创建新业务租户（发布 {@code TenantCreatedEvent}），并在指定初始 Owner 时同步创建其所有者成员记录。
     *
     * @param command 创建租户命令
     * @return 新建租户读模型
     */
    @Transactional(rollbackFor = Exception.class)
    public TenantView createTenant(CreateTenantCommand command) {
        String validTenantId = TenantIdValidator.validate(command.tenantId());
        if (tenantRepository.existsByTenantId(validTenantId)) {
            throw TenantErrorCode.TENANT_ALREADY_EXISTS.toConflictException();
        }
        String normalizedDomain = normalizeBlank(command.domain());
        if (normalizedDomain != null && tenantRepository.existsByDomain(normalizedDomain)) {
            throw TenantErrorCode.TENANT_DOMAIN_EXISTS.toConflictException();
        }

        Tenant tenant = Tenant.create(
                validTenantId,
                command.name(),
                normalizedDomain,
                command.contactName(),
                command.contactPhone(),
                command.expireTime(),
                command.maxMembers(),
                command.ownerAccountId()
        );
        Tenant saved = tenantRepository.save(tenant);

        if (command.ownerAccountId() != null) {
            TenantMember ownerMember = TenantMember.create(validTenantId, command.ownerAccountId(), true, Set.of());
            tenantMemberRepository.save(ownerMember);
        }
        return TenantView.of(saved);
    }

    /**
     * 分页查询租户列表。
     *
     * @param pageable 分页参数
     * @return 租户分页读模型
     */
    @Transactional(readOnly = true)
    public Page<TenantView> listTenants(Pageable pageable) {
        return tenantRepository.findAll(pageable).map(TenantView::of);
    }

    /**
     * 按租户业务编码查询租户详情。
     *
     * @param tenantId 租户业务编码
     * @return 租户读模型
     */
    @Transactional(readOnly = true)
    public TenantView getTenant(String tenantId) {
        return TenantView.of(findByTenantId(tenantId));
    }

    /**
     * 更新租户基础信息、有效期与成员配额。
     *
     * @param tenantId 租户业务编码
     * @param command  更新命令
     * @return 更新后的租户读模型
     */
    @Transactional(rollbackFor = Exception.class)
    public TenantView updateTenant(String tenantId, UpdateTenantCommand command) {
        Tenant tenant = findByTenantIdForUpdate(tenantId);
        if (command.domain() != null) {
            String normalizedDomain = normalizeBlank(command.domain());
            if (normalizedDomain != null
                    && tenantRepository.existsByDomainAndTenantIdNot(normalizedDomain, tenant.getTenantId())) {
                throw TenantErrorCode.TENANT_DOMAIN_EXISTS.toConflictException();
            }
        }
        tenant.updateInfo(
                command.name(),
                command.domain(),
                command.contactName(),
                command.contactPhone(),
                command.expireTime(),
                command.maxMembers()
        );
        return TenantView.of(tenantRepository.save(tenant));
    }

    /**
     * 停用指定租户（默认租户受保护）。
     *
     * @param tenantId 租户业务编码
     */
    @Transactional(rollbackFor = Exception.class)
    public void suspendTenant(String tenantId) {
        Tenant tenant = findByTenantIdForUpdate(tenantId);
        tenant.suspend();
        tenantRepository.save(tenant);
    }

    /**
     * 启用指定租户。
     *
     * @param tenantId 租户业务编码
     */
    @Transactional(rollbackFor = Exception.class)
    public void activateTenant(String tenantId) {
        Tenant tenant = findByTenantIdForUpdate(tenantId);
        tenant.activate();
        tenantRepository.save(tenant);
    }

    /**
     * 查询当前登录账号已加入且处于可用状态的租户选项列表。
     *
     * @param accountId       认证账号 ID
     * @param currentTenantId 当前令牌绑定的租户编码（可为 {@code null}）
     * @return 按最近活跃与默认租户优先排列的可用租户选项列表
     */
    @Transactional(readOnly = true)
    public List<TenantOptionView> listMyTenants(Long accountId, @Nullable String currentTenantId) {
        List<TenantMember> activeMembers = tenantMemberRepository.findByAccountIdAndStatus(
                accountId, TenantMemberStatus.ACTIVE);
        if (activeMembers.isEmpty()) {
            return List.of();
        }
        Set<String> tenantIds = activeMembers.stream()
                .map(TenantMember::getTenantId)
                .collect(Collectors.toSet());
        Map<String, Tenant> tenantById = tenantRepository.findByTenantIdIn(tenantIds).stream()
                .collect(Collectors.toMap(Tenant::getTenantId, Function.identity(), (a, b) -> a));

        LocalDateTime now = LocalDateTime.now();
        return activeMembers.stream()
                .filter(member -> {
                    Tenant tenant = tenantById.get(member.getTenantId());
                    return tenant != null && tenant.isAvailable(now);
                })
                .sorted(TenantMembershipOrdering.priorityComparator())
                .map(member -> {
                    Tenant tenant = Objects.requireNonNull(tenantById.get(member.getTenantId()));
                    return new TenantOptionView(
                            tenant.getTenantId(),
                            tenant.getName(),
                            member.isOwner(),
                            member.getLastActiveAt(),
                            tenant.getTenantId().equals(currentTenantId)
                    );
                })
                .toList();
    }

    private Tenant findByTenantId(String tenantId) {
        String validTenantId = TenantIdValidator.validate(tenantId);
        return tenantRepository.findByTenantId(validTenantId)
                .orElseThrow(TenantErrorCode.TENANT_NOT_FOUND::toNotFoundException);
    }

    private Tenant findByTenantIdForUpdate(String tenantId) {
        String validTenantId = TenantIdValidator.validate(tenantId);
        return tenantRepository.findByTenantIdForUpdate(validTenantId)
                .orElseThrow(TenantErrorCode.TENANT_NOT_FOUND::toNotFoundException);
    }

    private static @Nullable String normalizeBlank(@Nullable String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
