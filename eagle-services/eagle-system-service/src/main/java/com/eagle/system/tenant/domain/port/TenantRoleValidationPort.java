package com.eagle.system.tenant.domain.port;

import java.util.Set;

/**
 * 租户内角色分配校验端口（Driven Port）。
 *
 * <p>由下游 {@code userrole} 模块提供适配器实现，负责校验成员待分配的角色 ID 集合是否全部存在、
 * 处于启用状态、归属于目标租户，并拦截在非默认租户中分配平台级 {@code super_admin} 角色。
 */
public interface TenantRoleValidationPort {

    /**
     * 校验指定租户下待分配给成员的角色 ID 集合是否合法。
     *
     * <p>若存在角色不存在、已禁用、不属于 {@code tenantId} 或在非默认租户中违规包含 {@code super_admin}，
     * 则抛出对应的领域异常或资源不存在异常。
     *
     * @param tenantId 目标租户 ID
     * @param roleIds  待校验的角色 ID 集合
     */
    void validateRolesForTenant(String tenantId, Set<Long> roleIds);
}
