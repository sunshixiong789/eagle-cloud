package com.eagle.system.tenant.query;

import org.jspecify.annotations.Nullable;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 租户成员关系与可用性对外查询协同接口（Open Host Service）。
 *
 * <p>供 {@code userrole} 及定时任务等下游模块通过 Spring Modulith {@code tenant::query}
 * 查询租户授权上下文、同步默认租户成员关系并获取租户级成员与角色映射。
 */
public interface TenantMembershipQuery {

    /**
     * 解析账号在目标租户或默认自动挑选策略下的授权上下文。
     *
     * <p>指定 {@code requestedTenantId} 时校验租户存在性、可用性（非停用/未过期）及成员资格
     * （平台超级管理员免成员资格进入可用租户）；未指定时按 {@code lastActiveAt DESC} → 默认租户
     * {@code "0"} → {@code joinedAt ASC} 自动挑选可用租户，无可用成员关系时返回 {@link Optional#empty()}。
     *
     * @param accountId            认证账号 ID
     * @param requestedTenantId    请求指定的目标租户编码（{@code null} 表示自动挑选）
     * @param isPlatformSuperAdmin 账号是否具备平台级超级管理员身份
     * @return 解析成功的租户授权快照，无可用租户时返回 {@link Optional#empty()}
     */
    Optional<TenantAuthorizationSnapshot> resolveAuthorization(
            Long accountId,
            @Nullable String requestedTenantId,
            boolean isPlatformSuperAdmin);

    /**
     * 幂等确保平台默认租户主数据已就绪。
     */
    void ensureDefaultTenantExists();

    /**
     * 在默认租户下幂等同步账号成员关系及角色分配（供单租户兼容模式双写使用）。
     *
     * @param accountId 认证账号 ID
     * @param roleIds   默认租户内待同步的角色 ID 集合
     * @param owner     是否确保具备拥有者标识（传 {@code true} 时会提升为 Owner，传 {@code false} 不降级已有 Owner）
     */
    void syncDefaultTenantMembership(Long accountId, Set<Long> roleIds, boolean owner);

    /**
     * 清理指定账号在全部租户下的成员关系（账号注销时调用）。
     *
     * <p>实现须按租户编码升序加锁关联租户记录，防止与并发 Owner 降级/移除产生写偏斜或死锁。
     * 当被注销账号为某租户的唯一活跃 Owner 时，不自动提权普通成员，而是允许租户进入无 Owner
     * 待接管状态并输出告警日志，由平台超级管理员后续显式指定新所有者。
     *
     * @param accountId 认证账号 ID
     */
    void removeAllMembershipsForAccount(Long accountId);

    /**
     * 查询指定租户下全部启用状态成员的账号 ID 集合。
     *
     * @param tenantId 租户业务编码
     * @return 启用成员账号 ID 集合
     */
    Set<Long> findMemberAccountIds(String tenantId);

    /**
     * 批量查询指定租户下启用状态成员各自绑定的角色 ID 集合。
     *
     * @param tenantId   租户业务编码
     * @param accountIds 待查询的账号 ID 集合
     * @return 按账号 ID 索引的角色 ID 集合映射
     */
    Map<Long, Set<Long>> findMemberRoleIdsByAccountIds(String tenantId, Collection<Long> accountIds);

    /**
     * 查询指定租户下持有某角色的启用成员账号 ID 集合。
     *
     * @param tenantId 租户业务编码
     * @param roleId   角色 ID
     * @return 持有该角色的启用成员账号 ID 集合
     */
    Set<Long> findMemberAccountIdsByRoleId(String tenantId, Long roleId);

    /**
     * 为指定租户内的既有成员重新分配角色并执行租户作用域校验。
     *
     * @param tenantId  租户业务编码
     * @param accountId 认证账号 ID
     * @param roleIds   新角色 ID 集合
     */
    void assignMemberRoles(String tenantId, Long accountId, Set<Long> roleIds);

    /**
     * 查询全部处于激活且未过期状态的租户业务编码列表（供平台定时任务遍历）。
     *
     * @return 可用租户编码列表
     */
    List<String> findAllActiveTenantIds();
}
