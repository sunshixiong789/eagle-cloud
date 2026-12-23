package com.eagle.system.tenant.application.service;

import com.eagle.system.tenant.application.dto.TenantMemberView;
import com.eagle.common.tenant.TenantIdValidator;
import com.eagle.common.tenant.TenantRuntime;
import com.eagle.datajpa.tenant.JpaTenantScope;
import com.eagle.system.tenant.application.command.CreateTenantCommand;
import com.eagle.system.tenant.application.command.UpdateTenantCommand;
import com.eagle.system.tenant.application.dto.TenantView;
import com.eagle.system.tenant.application.support.TenantMembershipOrdering;
import com.eagle.system.tenant.domain.model.Tenant;
import com.eagle.system.tenant.domain.model.TenantMember;
import com.eagle.system.tenant.domain.model.enums.TenantErrorCode;
import com.eagle.system.tenant.domain.model.enums.TenantMemberStatus;
import com.eagle.system.tenant.domain.port.TenantAccountLifecyclePort;
import com.eagle.system.tenant.domain.port.TenantRoleProvisioningPort;
import com.eagle.system.tenant.domain.repository.TenantMemberRepository;
import com.eagle.system.tenant.domain.repository.TenantRepository;
import com.eagle.system.tenant.query.TenantOptionView;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 租户管理应用服务，负责租户主数据生命周期维护与当前用户可用租户列表查询。
 */
@Service
public class TenantApplicationService {

    private final TenantRepository tenantRepository;
    private final TenantMemberRepository tenantMemberRepository;
    private final TenantAccountLifecyclePort accountLifecycle;
    private final @Nullable TenantRoleProvisioningPort tenantRoleProvisioningPort;
    private final @Nullable PlatformTransactionManager transactionManager;

    @Autowired
    public TenantApplicationService(
            TenantRepository tenantRepository,
            TenantMemberRepository tenantMemberRepository,
            TenantAccountLifecyclePort accountLifecycle,
            Optional<TenantRoleProvisioningPort> tenantRoleProvisioningPort,
            Optional<PlatformTransactionManager> transactionManager) {
        this.tenantRepository = tenantRepository;
        this.tenantMemberRepository = tenantMemberRepository;
        this.accountLifecycle = accountLifecycle;
        this.tenantRoleProvisioningPort = tenantRoleProvisioningPort.orElse(null);
        this.transactionManager = transactionManager.orElse(null);
    }

    /**
     * 创建新业务租户，在同一数据库事务与新建租户上下文中原子完成租户保存、默认角色预置与初始所有者 {@code admin} 角色绑定。
     *
     * <p>不在方法级声明 {@code @Transactional}，而是先将 {@link JpaTenantScope} 切换至新租户编码，
     * 再开启独立的 {@code REQUIRES_NEW} 事务，确保 Hibernate {@code @TenantId} Session 与新租户精准绑定，
     * 避免与调用方当前租户上下文冲突；任一步骤失败均整体回滚，杜绝“租户已建但 Owner 无管理员角色”的半成品状态。
     *
     * @param command 创建租户命令
     * @return 新建租户读模型
     */
    public TenantView createTenant(CreateTenantCommand command) {
        String validTenantId = TenantIdValidator.validate(command.tenantId());
        try {
            return JpaTenantScope.call(validTenantId, () -> executeCreateTenantInNewTx(validTenantId, command));
        } catch (RuntimeException failure) {
            // 插入及提交都可能输掉并发查重，其他完整性错误仍交给原异常链处理。
            for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
                if (cause instanceof org.hibernate.exception.ConstraintViolationException violation
                        && "23505".equals(violation.getSQLState())) {
                    switch (violation.getConstraintName()) {
                        case "uk_tenant_tenant_id" -> throw TenantErrorCode.TENANT_ALREADY_EXISTS.toConflictException();
                        case "uk_tenant_domain" -> throw TenantErrorCode.TENANT_DOMAIN_EXISTS.toConflictException();
                        case null, default -> throw failure;
                    }
                }
            }
            throw failure;
        }
    }

    private TenantView executeCreateTenantInNewTx(String validTenantId, CreateTenantCommand command) {
        if (transactionManager == null) {
            return doCreateTenant(validTenantId, command);
        }
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return Objects.requireNonNull(tx.execute(status -> doCreateTenant(validTenantId, command)));
    }

    private TenantView doCreateTenant(String validTenantId, CreateTenantCommand command) {
        Long ownerAccountId = command.ownerAccountId();
        if (ownerAccountId != null) {
            accountLifecycle.lockForMembership(ownerAccountId);
        }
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
                ownerAccountId
        );
        Tenant saved = tenantRepository.save(tenant);

        Set<Long> ownerRoleIds = Set.of();
        if (!TenantRuntime.getDefaultTenantId().equals(validTenantId)) {
            if (tenantRoleProvisioningPort == null) {
                throw new IllegalStateException(
                        "缺少 TenantRoleProvisioningPort 实现，无法为新租户预置默认角色: tenantId=" + validTenantId);
            }
            Long adminRoleId = tenantRoleProvisioningPort.provisionDefaultRolesAndGetAdminRoleId(validTenantId);
            if (adminRoleId == null) {
                throw new IllegalStateException(
                        "新租户默认 admin 角色预置未返回有效 ID: tenantId=" + validTenantId);
            }
            ownerRoleIds = Set.of(adminRoleId);
        }

        if (ownerAccountId != null) {
            TenantMember ownerMember = TenantMember.create(
                    validTenantId, ownerAccountId, true, ownerRoleIds);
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
     * <p>事务边界外捕获并发修改域名引发的 {@code uk_tenant_domain} 唯一约束冲突并转换为 409。
     *
     * @param tenantId 租户业务编码
     * @param command  更新命令
     * @return 更新后的租户读模型
     */
    public TenantView updateTenant(String tenantId, UpdateTenantCommand command) {
        try {
            if (transactionManager == null) {
                return doUpdateTenant(tenantId, command);
            }
            TransactionTemplate tx = new TransactionTemplate(transactionManager);
            return Objects.requireNonNull(tx.execute(status -> doUpdateTenant(tenantId, command)));
        } catch (RuntimeException failure) {
            translateUniqueViolation(failure);
            throw failure;
        }
    }

    private TenantView doUpdateTenant(String tenantId, UpdateTenantCommand command) {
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

    private static void translateUniqueViolation(RuntimeException failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof org.hibernate.exception.ConstraintViolationException violation
                    && "23505".equals(violation.getSQLState())) {
                switch (violation.getConstraintName()) {
                    case "uk_tenant_tenant_id" -> throw TenantErrorCode.TENANT_ALREADY_EXISTS.toConflictException();
                    case "uk_tenant_domain" -> throw TenantErrorCode.TENANT_DOMAIN_EXISTS.toConflictException();
                    case null, default -> {
                        return;
                    }
                }
            }
        }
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

    public record Lifecycle(String state, @Nullable LocalDateTime expiresAt, @Nullable LocalDateTime closureDueAt) {
        static Lifecycle of(Tenant tenant, LocalDateTime now) {
            return new Lifecycle(tenant.lifecycle(now), tenant.getExpireTime(), tenant.getClosureDueAt());
        }
    }

    public enum Transition { REQUEST_CLOSURE, CANCEL_CLOSURE, COMPLETE_CLOSURE }

    @Transactional(readOnly = true)
    public Lifecycle lifecycle(String tenantId) {
        return Lifecycle.of(findByTenantId(tenantId), LocalDateTime.now());
    }

    @Transactional(rollbackFor = Exception.class)
    public Lifecycle transition(String tenantId, Transition action) {
        Tenant tenant = findByTenantIdForUpdate(tenantId);
        var now = LocalDateTime.now();
        switch (action) {
            case REQUEST_CLOSURE -> tenant.requestClosure(now);
            case CANCEL_CLOSURE -> tenant.cancelClosure(now);
            case COMPLETE_CLOSURE -> tenant.completeClosure(now);
        }
        return Lifecycle.of(tenant, now);
    }

    @Transactional(rollbackFor = Exception.class)
    public Lifecycle renew(String tenantId, LocalDateTime until) {
        Tenant tenant = findByTenantIdForUpdate(tenantId);
        var now = LocalDateTime.now();
        tenant.renew(until, now);
        return Lifecycle.of(tenant, now);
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
    @Transactional(readOnly = true)
    public Page<TenantMemberView> exportMembers(String tenantId, Pageable pageable) {
        Tenant tenant = findByTenantId(tenantId);
        if (!java.util.Set.of("ACTIVE", "EXPIRED").contains(tenant.lifecycle(LocalDateTime.now()))) {
            throw TenantErrorCode.TENANT_SUSPENDED.toForbiddenException();
        }
        return tenantMemberRepository.findByTenantId(tenant.getTenantId(), pageable).map(TenantMemberView::of);
    }
}
