package com.eagle.system.userrole.domain.model;

import com.eagle.datajpa.base.BaseAggregateRoot;
import com.eagle.common.exception.DomainException;
import com.eagle.system.userrole.domain.event.UserCreatedEvent;
import com.eagle.system.userrole.domain.event.UserUpdatedEvent;
import com.eagle.system.userrole.domain.model.enums.UserErrorCode;
import com.eagle.system.userrole.domain.model.valueobject.UserProfile;
import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ConstraintMode;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.BatchSize;
import org.jspecify.annotations.Nullable;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * 用户聚合根（充血模型）
 * <p>
 * 聚合边界：
 * <ul>
 *   <li>聚合内部：UserProfile（值对象）</li>
 *   <li>聚合外部引用：AccountId、RoleIds（只保存 ID）</li>
 * </ul>
 * <p>
 * 业务不变性：
 * <ul>
 *   <li>accountId 必填（关联认证账号）</li>
 *   <li>用户最多分配 10 个角色</li>
 * </ul>
 * <p>
 * 认证相关字段（password、phone、locked、wechatBinding）已迁移至 auth 域的 Account 聚合。
 * 部门 / 岗位模块已下线，原 deptId / postIds 字段一并移除。
 *
 * @author sunshixiong
 */
@Entity
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Table(name = "sys_user", comment = "系统用户表", indexes = {
        @Index(name = "idx_account_id", columnList = "account_id", unique = true),
        @Index(name = "idx_username", columnList = "username"),
        @Index(name = "idx_email", columnList = "email")
})
public class User extends BaseAggregateRoot<User> {

    // ==================== 聚合内部（值对象）====================

    @Nullable
    @Embedded
    private UserProfile profile;

    // ==================== 聚合根属性 ====================

    @Column(name = "account_id", unique = true, nullable = false, comment = "关联的认证账号 ID")
    private Long accountId;

    @Column(nullable = false, length = 64, comment = "用户名（冗余，来源于 Account）")
    private String username;

    @Nullable
    @Column(length = 100, comment = "邮箱")
    private String email;

    // ==================== 聚合外部引用（只保存 ID）====================

    /**
     * 历史单租户角色关联表字段，仅保留表结构向后兼容。
     * 角色分配权威来源已统一收敛至 {@code tenant} 模块的 {@code TenantMember}（{@code sys_tenant_member_role}）。
     */
    @Deprecated
    @BatchSize(size = 50)
    @ElementCollection(fetch = FetchType.LAZY)
    @CollectionTable(name = "sys_user_role",
            joinColumns = @JoinColumn(name = "user_id",
                    foreignKey = @ForeignKey(ConstraintMode.NO_CONSTRAINT)))
    @Column(name = "role_id")
    private Set<Long> roleIds = new HashSet<>();

    /**
     * 首次持久化前暂存待发布创建事件标记及手机号（{@code User} 表不存储手机号）。
     * {@link #onPostPersist()} 发布后立即清零。
     */
    @Transient
    private boolean pendingCreatedEvent;

    @Transient
    private @Nullable String createdPhone;

    // ==================== 业务方法（充血模型）====================

    /**
     * 创建新用户（静态工厂方法）
     * <p>
     * 业务规则：
     * <ul>
     *   <li>accountId 必填（关联认证账号）</li>
     *   <li>新用户默认无角色</li>
     * </ul>
     *
     * @param accountId 关联的 Account ID（必填）
     * @param username  用户名（冗余，来源于 Account）
     * @param email     邮箱（可选）
     * @param profile   用户资料（可选）
     * @return 新创建的用户实例
     * @throws DomainException 当 accountId 为空时
     */
    public static User create(Long accountId, String username,
                              @Nullable String email, @Nullable UserProfile profile) {
        if (accountId == null) {
            throw UserErrorCode.USERNAME_REQUIRED.toDomainException();
        }
        User user = new User();
        user.accountId = accountId;
        user.username = username;
        user.email = email;
        user.profile = profile;
        user.pendingCreatedEvent = true;
        return user;
    }

    /**
     * 从 AccountCreatedEvent 创建用户（社交/短信登录自动注册）
     *
     * @param accountId 关联的 Account ID
     * @param username  用户名（冗余）
     * @param phone     手机号（仅用于事件，User 不存储）
     * @param profile   用户资料（可选）
     * @return 新创建的用户
     */
    public static User createForAccount(Long accountId, String username,
                                        @Nullable String phone, @Nullable UserProfile profile) {
        User user = new User();
        user.accountId = accountId;
        user.username = username;
        user.email = null;
        user.profile = profile;
        user.pendingCreatedEvent = true;
        user.createdPhone = phone;
        return user;
    }

    /**
     * 首次 INSERT 后自动注册 {@link UserCreatedEvent}，确保携带数据库分配的 {@code userId}。
     */
    @PostPersist
    private void onPostPersist() {
        if (pendingCreatedEvent) {
            registerEvent(new UserCreatedEvent(getId(), username, createdPhone, email));
            pendingCreatedEvent = false;
            createdPhone = null;
        }
    }

    /**
     * 获取历史角色 ID 视图。
     *
     * @deprecated 角色分配权威来源已统一迁移至 {@code tenant} 模块的 {@code TenantMember}，
     *             请通过 {@code TenantMembershipQuery} 读取。
     */
    @Deprecated
    public Set<Long> getRoleIds() {
        return Collections.unmodifiableSet(this.roleIds);
    }

    /**
     * 更新用户资料
     */
    public void updateProfile(UserProfile newProfile) {
        this.profile = newProfile;
        this.registerEvent(new UserUpdatedEvent(this.getId(), this.username));
    }

    /**
     * 更新联系方式
     *
     * @param email 邮箱（可选）
     */
    public void updateContact(@Nullable String email) {
        if (email != null) {
            this.email = email;
        }
        this.registerEvent(new UserUpdatedEvent(this.getId(), this.username));
    }

    /**
     * 分配角色（历史单租户字段）。
     *
     * @param roleIds 角色 ID 集合（null 表示清空角色）
     * @throws DomainException 当角色数量超过 10 个时
     * @deprecated 角色分配权威来源已统一迁移至 {@code tenant} 模块的 {@code TenantMember}，
     *             请通过 {@code TenantMembershipCommand#assignMemberRoles} 变更角色。
     */
    @Deprecated
    public void assignRoles(Set<Long> roleIds) {
        // 校验业务不变性：用户最多分配 10 个角色
        if (roleIds != null && roleIds.size() > 10) {
            throw UserErrorCode.MAX_ROLES_EXCEEDED.toDomainException();
        }
        // 在原 JPA 托管集合上操作，避免替换 PersistentSet 导致变更丢失
        this.roleIds.clear();
        if (roleIds != null) {
            this.roleIds.addAll(roleIds);
        }
        this.registerEvent(new UserUpdatedEvent(this.getId(), this.username));
    }
}
