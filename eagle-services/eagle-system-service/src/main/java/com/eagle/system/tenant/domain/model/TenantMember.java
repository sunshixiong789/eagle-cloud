package com.eagle.system.tenant.domain.model;

import com.eagle.common.exception.codes.CommonErrorCode;
import com.eagle.common.tenant.TenantIdValidator;
import com.eagle.datajpa.base.BaseAggregateRoot;
import com.eagle.system.tenant.domain.model.enums.TenantErrorCode;
import com.eagle.system.tenant.domain.model.enums.TenantMemberStatus;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ConstraintMode;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.BatchSize;
import org.jspecify.annotations.Nullable;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;

/**
 * 租户成员聚合根（{@code sys_tenant_member}）。
 *
 * <p>描述全局认证账号（{@code accountId}）在某个租户下的成员资格、Owner 标识与租户内角色分配。
 */
@Entity
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Table(name = "sys_tenant_member", comment = "租户成员表",
        uniqueConstraints = @UniqueConstraint(name = "uk_tenant_member", columnNames = {"tenant_id", "account_id"}),
        indexes = {
                @Index(name = "idx_tenant_member_account", columnList = "account_id"),
                @Index(name = "idx_tenant_member_tenant_status", columnList = "tenant_id, status")
        })
public class TenantMember extends BaseAggregateRoot<TenantMember> {

    /**
     * 单个租户成员最多允许分配的角色数量上限。
     */
    public static final int MAX_ROLES_PER_MEMBER = 10;

    @Column(name = "tenant_id", nullable = false, updatable = false, length = 64, comment = "租户 ID")
    private String tenantId;

    @Column(name = "account_id", nullable = false, updatable = false, comment = "认证账号 ID")
    private Long accountId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20, comment = "成员状态")
    private TenantMemberStatus status = TenantMemberStatus.ACTIVE;

    @Column(nullable = false, comment = "是否为租户拥有者")
    private boolean owner;

    @Column(name = "joined_at", nullable = false, comment = "加入租户时间")
    private LocalDateTime joinedAt;

    @Nullable
    @Column(name = "last_active_at", comment = "最近活跃时间")
    private LocalDateTime lastActiveAt;

    @BatchSize(size = 50)
    @ElementCollection(fetch = FetchType.LAZY)
    @CollectionTable(name = "sys_tenant_member_role",
            joinColumns = @JoinColumn(name = "member_id",
                    foreignKey = @ForeignKey(ConstraintMode.NO_CONSTRAINT)))
    @Column(name = "role_id", nullable = false)
    private Set<Long> roleIds = new HashSet<>();

    /**
     * 创建租户成员聚合根。
     *
     * @param tenantId  所属租户 ID
     * @param accountId 认证账号 ID
     * @param owner     是否为租户拥有者
     * @param roleIds   初始分配的角色 ID 集合（可选，最多 10 个）
     * @return 新建租户成员
     */
    public static TenantMember create(
            String tenantId,
            @Nullable Long accountId,
            boolean owner,
            @Nullable Set<Long> roleIds) {
        String validTenantId = TenantIdValidator.validate(tenantId);
        if (accountId == null) {
            throw CommonErrorCode.INVALID_PARAMETER.toDomainException();
        }
        validateRoleLimit(roleIds);

        TenantMember member = new TenantMember();
        member.tenantId = validTenantId;
        member.accountId = accountId;
        member.status = TenantMemberStatus.ACTIVE;
        member.owner = owner;
        member.joinedAt = LocalDateTime.now();
        if (roleIds != null) {
            member.roleIds.addAll(roleIds);
        }
        return member;
    }

    /**
     * 获取成员已分配角色 ID 的只读视图。
     *
     * @return 不可变角色 ID 集合
     */
    public Set<Long> getRoleIds() {
        return Collections.unmodifiableSet(this.roleIds);
    }

    /**
     * 替换成员在当前租户内的角色集合（传入 {@code null} 表示清空角色，上限 10 个）。
     *
     * @param roleIds 新角色 ID 集合（可选）
     */
    public void assignRoles(@Nullable Set<Long> roleIds) {
        validateRoleLimit(roleIds);
        this.roleIds.clear();
        if (roleIds != null) {
            this.roleIds.addAll(roleIds);
        }
    }

    /**
     * 提升为租户拥有者。
     */
    public void promoteToOwner() {
        this.owner = true;
    }

    /**
     * 取消租户拥有者身份。
     */
    public void demoteOwner() {
        this.owner = false;
    }

    /**
     * 启用成员。
     */
    public void enable() {
        this.status = TenantMemberStatus.ACTIVE;
    }

    /**
     * 禁用成员。
     */
    public void disable() {
        this.status = TenantMemberStatus.DISABLED;
    }

    /**
     * 判断成员是否处于启用状态。
     *
     * @return 启用返回 {@code true}
     */
    public boolean isActive() {
        return this.status == TenantMemberStatus.ACTIVE;
    }

    /**
     * 刷新成员在当前租户下的最近活跃时间。
     *
     * @param now 活跃时间
     */
    public void touchLastActive(LocalDateTime now) {
        this.lastActiveAt = Objects.requireNonNull(now, "now must not be null");
    }

    private static void validateRoleLimit(@Nullable Set<Long> roleIds) {
        if (roleIds != null && roleIds.size() > MAX_ROLES_PER_MEMBER) {
            throw TenantErrorCode.TENANT_MEMBER_LIMIT_EXCEEDED.toDomainException();
        }
    }
}
