package com.eagle.system.tenant.domain.model;

import com.eagle.common.exception.codes.CommonErrorCode;
import com.eagle.common.tenant.TenantIdValidator;
import com.eagle.common.tenant.TenantRuntime;
import com.eagle.datajpa.base.BaseAggregateRoot;
import com.eagle.system.tenant.domain.event.TenantCreatedEvent;
import com.eagle.system.tenant.domain.model.enums.TenantErrorCode;
import com.eagle.system.tenant.domain.model.enums.TenantStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

import java.time.LocalDateTime;
import java.util.function.LongSupplier;

/**
 * 租户聚合根（{@code sys_tenant}）。
 *
 * <p>维护租户生命周期、自定义域名、联系人信息、到期时间及成员配额不变性。
 */
@Entity
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Table(name = "sys_tenant", comment = "系统租户表",
        uniqueConstraints = {
                @UniqueConstraint(name = "uk_tenant_tenant_id", columnNames = "tenant_id"),
                @UniqueConstraint(name = "uk_tenant_domain", columnNames = "domain")
        },
        indexes = {
                @Index(name = "idx_tenant_status", columnList = "status")
        })
public class Tenant extends BaseAggregateRoot<Tenant> {

    private static final String DEFAULT_TENANT_ID = "0";

    @Column(name = "tenant_id", nullable = false, updatable = false, length = 64, comment = "租户业务编码")
    private String tenantId;

    @Column(nullable = false, length = 128, comment = "租户名称")
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20, comment = "租户状态")
    private TenantStatus status = TenantStatus.ACTIVE;

    @Nullable
    @Column(length = 128, comment = "自定义域名")
    private String domain;

    @Nullable
    @Column(name = "contact_name", length = 64, comment = "联系人姓名")
    private String contactName;

    @Nullable
    @Column(name = "contact_phone", length = 20, comment = "联系人电话")
    private String contactPhone;

    @Nullable
    @Column(name = "expire_time", comment = "到期时间")
    private LocalDateTime expireTime;

    @Nullable
    @Column(name = "max_members", comment = "最大成员配额")
    private Integer maxMembers;

    @Nullable
    @Column(name = "closure_due_at")
    private LocalDateTime closureDueAt;

    /** 旧读端仍以 SUSPENDED 拒绝业务访问，DELETED 永远表示已关闭。 */
    public String lifecycle(LocalDateTime now) {
        if (status == TenantStatus.DELETED) {
            return "CLOSED";
        }
        if (closureDueAt != null) {
            return "CLOSING";
        }
        return status == TenantStatus.ACTIVE && !isAvailable(now) ? "EXPIRED" : status.name();
    }

    public void renew(LocalDateTime until, LocalDateTime now) {
        ensureNotDefaultTenant();
        ensureNotDeleted();
        if (!until.isAfter(now) || expireTime == null || !until.isAfter(expireTime)) {
            throw CommonErrorCode.INVALID_PARAMETER.toDomainException();
        }
        expireTime = until;
    }

    public void requestClosure(LocalDateTime now) {
        ensureNotDefaultTenant();
        assertAvailable(now);
        status = TenantStatus.SUSPENDED;
        closureDueAt = now.plusDays(7);
    }

    public void cancelClosure(LocalDateTime now) {
        if (status != TenantStatus.SUSPENDED || closureDueAt == null || !now.isBefore(closureDueAt)
                || (expireTime != null && !expireTime.isAfter(now))) {
            throw TenantErrorCode.TENANT_CLOSURE_DENIED.toDomainException();
        }
        status = TenantStatus.ACTIVE;
        closureDueAt = null;
    }

    public void completeClosure(LocalDateTime now) {
        if (status != TenantStatus.SUSPENDED || closureDueAt == null || now.isBefore(closureDueAt)) {
            throw TenantErrorCode.TENANT_CLOSURE_DENIED.toDomainException();
        }
        closureDueAt = null;
        markDeleted();
    }

    public void assertMutable() {
        ensureNotDeleted();
        if (expireTime != null && !expireTime.isAfter(LocalDateTime.now())) {
            throw TenantErrorCode.TENANT_EXPIRED.toForbiddenException();
        }
    }

    /**
     * 创建业务租户并注册 {@link TenantCreatedEvent}。
     *
     * @param tenantId       租户业务编码
     * @param name           租户名称
     * @param domain         自定义域名（可选）
     * @param contactName    联系人姓名（可选）
     * @param contactPhone   联系人电话（可选）
     * @param expireTime     到期时间（可选，{@code null} 表示永久有效）
     * @param maxMembers     最大成员配额（可选，{@code null} 表示不限制）
     * @param ownerAccountId 初始所有者账号 ID（可选）
     * @return 新建租户聚合根
     */
    public static Tenant create(
            String tenantId,
            String name,
            @Nullable String domain,
            @Nullable String contactName,
            @Nullable String contactPhone,
            @Nullable LocalDateTime expireTime,
            @Nullable Integer maxMembers,
            @Nullable Long ownerAccountId) {
        String validTenantId = TenantIdValidator.validate(tenantId);
        String validName = requireNonBlankName(name);
        validateMaxMembers(maxMembers);

        Tenant tenant = new Tenant();
        tenant.tenantId = validTenantId;
        tenant.name = validName;
        tenant.status = TenantStatus.ACTIVE;
        tenant.domain = normalizeBlank(domain);
        tenant.contactName = normalizeBlank(contactName);
        tenant.contactPhone = normalizeBlank(contactPhone);
        tenant.expireTime = expireTime;
        tenant.maxMembers = maxMembers;
        tenant.registerEvent(new TenantCreatedEvent(validTenantId, ownerAccountId));
        return tenant;
    }

    /**
     * 创建平台默认租户（启动初始化种子专用，不发布 {@link TenantCreatedEvent}）。
     *
     * @param tenantId 默认租户编码
     * @param name     默认租户名称
     * @return 默认租户聚合根
     */
    public static Tenant createDefault(String tenantId, String name) {
        String validTenantId = TenantIdValidator.validate(tenantId);
        String validName = requireNonBlankName(name);

        Tenant tenant = new Tenant();
        tenant.tenantId = validTenantId;
        tenant.name = validName;
        tenant.status = TenantStatus.ACTIVE;
        return tenant;
    }

    /**
     * 在持有租户写锁时校验新增活跃成员的名额，无配额限制时跳过计数。
     */
    public void assertMemberSlotAvailable(LongSupplier activeMemberCount) {
        if (maxMembers != null && activeMemberCount.getAsLong() >= maxMembers) {
            throw TenantErrorCode.TENANT_MEMBER_LIMIT_EXCEEDED.toDomainException();
        }
    }

    /**
     * 更新租户基础信息、有效期与成员配额（已删除租户不可修改）。
     *
     * @param name         新租户名称（{@code null} 表示保持不变）
     * @param domain       新自定义域名（{@code null} 表示保持不变）
     * @param contactName  新联系人姓名（{@code null} 表示保持不变）
     * @param contactPhone 新联系人电话（{@code null} 表示保持不变）
     * @param expireTime   新到期时间（{@code null} 表示保持不变）
     * @param maxMembers   新最大成员配额（{@code null} 表示保持不变）
     */
    public void updateInfo(
            @Nullable String name,
            @Nullable String domain,
            @Nullable String contactName,
            @Nullable String contactPhone,
            @Nullable LocalDateTime expireTime,
            @Nullable Integer maxMembers) {
        assertMutable();
        if (name != null) {
            this.name = requireNonBlankName(name);
        }
        if (domain != null) {
            this.domain = normalizeBlank(domain);
        }
        if (contactName != null) {
            this.contactName = normalizeBlank(contactName);
        }
        if (contactPhone != null) {
            this.contactPhone = normalizeBlank(contactPhone);
        }
        if (expireTime != null) {
            ensureNotDefaultTenant();
            this.expireTime = expireTime;
        }
        if (maxMembers != null) {
            validateMaxMembers(maxMembers);
            this.maxMembers = maxMembers;
        }
    }

    /**
     * 停用租户（默认租户 {@code "0"} 受保护，已删除租户不可操作）。
     */
    public void suspend() {
        ensureNotDefaultTenant();
        ensureNotDeleted();
        this.status = TenantStatus.SUSPENDED;
    }

    /**
     * 启用租户（已删除租户不可恢复）。
     */
    public void activate() {
        ensureNotDeleted();
        this.status = TenantStatus.ACTIVE;
    }

    /**
     * 标记删除租户（默认租户 {@code "0"} 受保护）。
     */
    public void markDeleted() {
        ensureNotDefaultTenant();
        if (closureDueAt != null) {
            throw TenantErrorCode.TENANT_CLOSURE_DENIED.toDomainException();
        }
        this.status = TenantStatus.DELETED;
    }

    /**
     * 判断租户在给定时刻是否处于可用状态（激活且未过期）。
     *
     * @param now 当前时间
     * @return 可用返回 {@code true}
     */
    public boolean isAvailable(LocalDateTime now) {
        return this.status == TenantStatus.ACTIVE
                && (this.expireTime == null || this.expireTime.isAfter(now));
    }

    /**
     * 校验租户在给定时刻必须可用，否则抛出对应禁用/过期异常。
     *
     * @param now 当前时间
     */
    public void assertAvailable(LocalDateTime now) {
        if (this.status != TenantStatus.ACTIVE) {
            throw TenantErrorCode.TENANT_SUSPENDED.toForbiddenException();
        }
        if (this.expireTime != null && !this.expireTime.isAfter(now)) {
            throw TenantErrorCode.TENANT_EXPIRED.toForbiddenException();
        }
    }

    private void ensureNotDefaultTenant() {
        if (DEFAULT_TENANT_ID.equals(this.tenantId)
                || TenantRuntime.getDefaultTenantId().equals(this.tenantId)) {
            throw TenantErrorCode.DEFAULT_TENANT_PROTECTED.toDomainException();
        }
    }

    private void ensureNotDeleted() {
        if (this.status == TenantStatus.DELETED || closureDueAt != null) {
            throw TenantErrorCode.TENANT_SUSPENDED.toForbiddenException();
        }
    }

    private static String requireNonBlankName(@Nullable String name) {
        if (name == null || name.isBlank()) {
            throw CommonErrorCode.INVALID_PARAMETER.toDomainException();
        }
        return name.trim();
    }

    private static void validateMaxMembers(@Nullable Integer maxMembers) {
        if (maxMembers != null && maxMembers <= 0) {
            throw CommonErrorCode.INVALID_PARAMETER.toDomainException();
        }
    }

    private static @Nullable String normalizeBlank(@Nullable String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
