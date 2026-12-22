package com.eagle.system.tenant.query;

import org.jspecify.annotations.Nullable;
import jakarta.persistence.criteria.CommonAbstractCriteria;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Predicate;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 租户成员关系与可用性对外只读查询接口（Open Host Service - Query）。
 *
 * <p>仅提供无写副作用的只读查询，供 {@code userrole} 及定时任务等下游模块通过 Spring Modulith
 * {@code tenant::query} 解析租户授权快照与租户级成员角色映射；成员变更与活跃时间更新统一走
 * {@code tenant::command}。
 */
public interface TenantMembershipQuery {

    /** 返回租户内活跃成员的数据库筛选条件，角色为空时匹配任意角色，非法租户编码抛出业务异常。 */
    ActiveAccounts activeAccounts(String tenantId, @Nullable Long roleId);

    /** 在调用方本地只读查询中组合成员条件，不传输全部账号或暴露成员实体。 */
    @FunctionalInterface
    interface ActiveAccounts {
        /** 根据构造器、外层查询和账号列创建相关子查询，返回成员存在条件。 */
        Predicate matches(CriteriaBuilder builder, CommonAbstractCriteria query, Expression<Long> accountId);
    }

    /**
     * 只读解析账号在目标租户或默认自动挑选策略下的授权上下文（不触发写库副作用）。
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
     * 从可用且活跃的成员中优先选择已确认租户。
     * @param accountId 账号 ID
     * @param preferred 已确认租户，不用于授予成员身份
     * @return 优先租户不可用时回退至原排序，无可用成员时为空
     */
    Optional<TenantAuthorizationSnapshot> resolvePreferred(Long accountId, String preferred);

    /**
     * 批量查询指定租户下启用状态成员各自绑定的角色 ID 集合。
     *
     * @param tenantId   租户业务编码
     * @param accountIds 待查询的账号 ID 集合
     * @return 按账号 ID 索引的角色 ID 集合映射
     */
    Map<Long, Set<Long>> findMemberRoleIdsByAccountIds(String tenantId, Collection<Long> accountIds);

    /**
     * 查询全部处于激活且未过期状态的租户业务编码列表（供平台定时任务遍历）。
     *
     * @return 可用租户编码列表
     */
    List<String> findAllActiveTenantIds();

    /** 判断任意状态的成员是否仍引用目标租户的角色，调用方需持有该租户锁。 */
    boolean isRoleReferenced(String tenantId, Long roleId);
}
