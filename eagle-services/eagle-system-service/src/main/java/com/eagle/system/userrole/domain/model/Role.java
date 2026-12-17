package com.eagle.system.userrole.domain.model;

import com.eagle.common.exception.codes.CommonErrorCode;
import java.util.Set;
import java.util.stream.Collectors;
import com.eagle.datajpa.base.TenantAuditableEntity;
import com.eagle.system.userrole.domain.model.enums.DataScope;
import com.eagle.system.userrole.domain.model.enums.RoleStatus;
import com.eagle.system.userrole.domain.model.enums.RoleType;
import com.eagle.system.userrole.domain.model.enums.SystemErrorCode;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/**
 * 角色聚合根（充血模型）
 *
 * @author sunshixiong
 */
@Getter
@Entity
@Table(name = "sys_role", comment = "系统角色表",
        uniqueConstraints = @UniqueConstraint(name = "uk_role_tenant_code", columnNames = {"tenant_id", "role_code"}),
        indexes = {
                @Index(name = "idx_role_tenant_type", columnList = "tenant_id, role_type"),
                @Index(name = "idx_role_tenant_status", columnList = "tenant_id, status")
        })
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Role extends TenantAuditableEntity {

    @NotBlank(message = "角色名称不能为空")
    @Size(max = 64, message = "角色名称长度不能超过64个字符")
    @Column(nullable = false, length = 64, comment = "角色名称")
    private String roleName;

    @NotBlank(message = "角色标识不能为空")
    @Size(max = 64, message = "角色标识长度不能超过64个字符")
    @Column(nullable = false, length = 64, comment = "角色标识")
    private String roleCode;

    @Size(max = 255, message = "角色描述长度不能超过255个字符")
    @Column(length = 255, comment = "角色描述")
    @Nullable
    private String roleDesc;

    @NotNull(message = "角色类型不能为空")
    @Column(nullable = false, length = 20, comment = "角色类型")
    @Enumerated(EnumType.STRING)
    private RoleType roleType = RoleType.BUSINESS;

    @NotNull(message = "数据范围不能为空")
    @Column(nullable = false, length = 20, comment = "数据范围")
    @Enumerated(EnumType.STRING)
    private DataScope dataScope = DataScope.SELF;

    @Column(length = 2000)
    @Nullable
    private String customAccounts;

    @NotNull(message = "排序值不能为空")
    @Column(nullable = false, comment = "排序值")
    private Integer sortOrder = 0;

    @NotNull(message = "角色状态不能为空")
    @Column(nullable = false, length = 20, comment = "角色状态")
    @Enumerated(EnumType.STRING)
    private RoleStatus status = RoleStatus.NORMAL;

    // ==================== 业务方法（充血模型）====================

    /**
     * 创建业务角色（静态工厂方法）
     */
    public static Role create(String roleName, String roleCode, @Nullable String roleDesc, Integer sortOrder) {
        Role role = new Role();
        role.roleName = roleName;
        role.roleCode = roleCode;
        role.roleDesc = roleDesc;
        role.sortOrder = sortOrder;
        role.roleType = RoleType.BUSINESS;
        role.dataScope = DataScope.SELF;
        role.status = RoleStatus.NORMAL;
        return role;
    }

    /**
     * 创建系统角色（静态工厂方法）
     * <p>
     * 系统角色由初始化器预置，不可通过 API 创建或删除。
     *
     * @param roleName  角色名称
     * @param roleCode  角色标识
     * @param roleDesc  角色描述
     * @param sortOrder 排序值
     * @param dataScope 数据范围
     * @return 新创建的系统角色
     */
    public static Role createSystemRole(String roleName, String roleCode, @Nullable String roleDesc,
                                        Integer sortOrder, DataScope dataScope) {
        Role role = new Role();
        role.roleName = roleName;
        role.roleCode = roleCode;
        role.roleDesc = roleDesc;
        role.sortOrder = sortOrder;
        role.roleType = RoleType.SYSTEM;
        role.dataScope = dataScope;
        role.status = RoleStatus.NORMAL;
        return role;
    }

    /**
     * 更新角色信息（系统内置角色受保护，不允许修改）。
     */
    public void updateInfo(@Nullable String roleName, @Nullable String roleDesc, @Nullable Integer sortOrder) {
        ensureNotSystemRole();
        if (roleName != null) {
            this.roleName = roleName;
        }
        if (roleDesc != null) {
            this.roleDesc = roleDesc;
        }
        if (sortOrder != null) {
            this.sortOrder = sortOrder;
        }
    }

    /**
     * 校验角色是否允许删除（系统内置角色不可删除）。
     */
    public void assertDeletable() {
        ensureNotSystemRole();
    }

    /**
     * 启用角色
     */
    public void enable() {
        this.status = RoleStatus.NORMAL;
    }

    /**
     * 禁用角色（系统内置角色受保护，不允许禁用）。
     */
    public void disable() {
        ensureNotSystemRole();
        this.status = RoleStatus.DISABLED;
    }

    private void ensureNotSystemRole() {
        if (isSystemRole()) {
            throw SystemErrorCode.ROLE_SYSTEM_PROTECTED.toDomainException();
        }
    }

    /**
     * 判断角色是否启用
     */
    public boolean isActive() {
        return RoleStatus.NORMAL.equals(this.status);
    }

    /**
     * 判断是否为系统内置角色（由初始化器预置，禁止通过 API 删除）。
     */
    public boolean isSystemRole() {
        return RoleType.SYSTEM.equals(this.roleType);
    }
    public void configureScope(DataScope scope, Set<Long> owners) {
        ensureNotSystemRole();
        if (scope == DataScope.DEPT || scope == DataScope.DEPT_AND_CHILD
                || (scope == DataScope.CUSTOM) == owners.isEmpty()
                || owners.size() > 100 || owners.stream().anyMatch(id -> id <= 0)) {
            throw CommonErrorCode.INVALID_PARAMETER.toDomainException();
        }
        this.dataScope = scope;
        this.customAccounts = owners.isEmpty() ? null : owners.stream().sorted()
                .map(String::valueOf).collect(Collectors.joining(","));
    }

    public Set<Long> customOwners() {
        String ids = customAccounts;
        return ids == null ? Set.of() : java.util.Arrays.stream(ids.split(","))
                .map(Long::valueOf).collect(Collectors.toUnmodifiableSet());
    }
}
