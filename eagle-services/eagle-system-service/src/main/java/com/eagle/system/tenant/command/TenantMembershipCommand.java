package com.eagle.system.tenant.command;

import java.util.Set;

/**
 * 租户成员关系与默认租户生命周期对外写协同接口（Open Host Service - Command）。
 *
 * <p>显式声明跨模块写边界（Spring Modulith {@code tenant::command}），与只读查询契约
 * {@code tenant::query} 彻底分离。供 {@code userrole} 等核心域在同服务强一致生命周期场景下
 * 协同维护租户成员与角色分配（{@code TenantMember} 是账号在租户内角色分配的唯一权威来源）。
 */
public interface TenantMembershipCommand {

    /**
     * 幂等确保平台默认租户主数据已就绪。
     */
    void ensureDefaultTenantExists();

    /**
     * 在默认租户下幂等同步账号成员关系及角色分配（供账号注册初始化与启动期管理员兜底使用）。
     *
     * @param accountId 认证账号 ID
     * @param roleIds   默认租户内待同步的角色 ID 集合
     * @param owner     是否确保具备拥有者标识（传 {@code true} 时会提升为 Owner，传 {@code false} 不降级已有 Owner）
     */
    void syncDefaultTenantMembership(Long accountId, Set<Long> roleIds, boolean owner);

    /**
     * 为指定租户内的成员重新分配角色并执行租户作用域与角色上限校验。
     *
     * <p>多租户模式下要求目标账号已是该租户成员（否则抛出成员不存在异常）；
     * 单租户模式下针对默认租户兼容历史无成员记录账号，校验通过后自动补建默认租户成员。
     *
     * @param tenantId  租户业务编码
     * @param accountId 认证账号 ID
     * @param roleIds   新角色 ID 集合
     */
    void assignMemberRoles(String tenantId, Long accountId, Set<Long> roleIds);

    /**
     * 清理指定账号在全部租户下的成员关系（账号注销时调用，按租户编码升序加锁防死锁）。
     *
     * @param accountId 认证账号 ID
     */
    void removeAllMembershipsForAccount(Long accountId);

    /**
     * 独立事务刷新成员活跃时间，仅连续触达同一租户时节流。授权查询不得调用，登录选择由 Auth 确认。
     *
     * @param tenantId  租户业务编码
     * @param accountId 认证账号 ID
     */
    void touchLastActive(String tenantId, Long accountId);
}
