package com.eagle.system.tenant.domain.port;

/**
 * 租户默认角色预置端口（Driven Port）。
 *
 * <p>由下游 {@code userrole} 模块提供适配器实现，在新建业务租户的同一数据库事务与目标租户上下文内
 * 幂等预置隔离的租户默认系统角色（{@code admin} 与 {@code user}，绝不包含平台级 {@code super_admin}），
 * 并返回新租户 {@code admin} 角色 ID 供初始所有者原子绑定。
 */
public interface TenantRoleProvisioningPort {

    /**
     * 为新创建的业务租户预置默认系统角色并返回租户 {@code admin} 角色 ID。
     *
     * <p>调用方须确保当前事务与租户上下文已绑定至 {@code tenantId}；若角色预置失败或无法获取有效的
     * {@code admin} 角色 ID，须抛出运行时异常以触发租户创建事务整体回滚。
     *
     * @param tenantId 新建业务租户编码（非默认租户）
     * @return 新租户 {@code admin} 角色 ID
     */
    Long provisionDefaultRolesAndGetAdminRoleId(String tenantId);
}
