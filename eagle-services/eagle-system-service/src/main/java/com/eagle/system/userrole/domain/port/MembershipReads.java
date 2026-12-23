package com.eagle.system.userrole.domain.port;

import org.jspecify.annotations.Nullable;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** 用户角色模块所需的本地成员只读能力，不触发成员变更或远程调用。 */
public interface MembershipReads {

    /** 授权所需的租户与角色，平台管理员免成员进入时 member 为 false。 */
    record Selection(String tenantId, Set<Long> roleIds, boolean member) {
        public Selection {
            roleIds = Set.copyOf(roleIds);
        }
    }

    /**
     * 解析当前账号的授权范围，无成员时返回空，显式租户不可用时沿用上游业务异常。
     *
     * @param accountId 账号标识
     * @param requestedTenantId 指定租户，空时按默认策略选择
     * @param platformAdmin 是否为平台超级管理员
     * @return 可用的授权范围
     */
    Optional<Selection> resolveAuthorization(Long accountId, @Nullable String requestedTenantId, boolean platformAdmin);

    /**
     * 按已确认偏好选择可用成员，偏好失效时按默认策略回退，查询异常向上传递。
     *
     * @param accountId 账号标识
     * @param preferred 已确认的租户
     * @return 可用的授权范围，无可用成员时为空
     */
    Optional<Selection> resolvePreferred(Long accountId, String preferred);

    /**
     * 按当前页账号读取活跃成员的角色，查询异常不降级为空集合。
     *
     * @param tenantId 目标租户
     * @param accountIds 账号集合
     * @return 账号到角色标识的映射
     */
    Map<Long, Set<Long>> findMemberRoleIdsByAccountIds(String tenantId, Collection<Long> accountIds);

    /**
     * 删除角色前核对成员引用，读取失败则阻断删除。
     *
     * @param tenantId 目标租户
     * @param roleId 角色标识
     * @return 角色仍被引用时为真
     */
    boolean isRoleReferenced(String tenantId, Long roleId);
}
