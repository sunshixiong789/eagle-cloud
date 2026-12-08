package com.eagle.system.tenant.query;

import java.util.Set;

/**
 * 租户授权解析快照。
 *
 * @param tenantId 最终解析落定的租户业务编码
 * @param roleIds  账号在该租户下的角色 ID 集合（平台超管免成员进入时为空集合）
 * @param member   当前账号是否为该租户的正式成员
 */
public record TenantAuthorizationSnapshot(
        String tenantId,
        Set<Long> roleIds,
        boolean member
) {

    public TenantAuthorizationSnapshot {
        roleIds = roleIds == null ? Set.of() : Set.copyOf(roleIds);
    }
}
