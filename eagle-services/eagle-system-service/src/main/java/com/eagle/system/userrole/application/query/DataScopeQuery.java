package com.eagle.system.userrole.application.query;

import java.util.Set;

/** 为当前租户的业务域提供只读数据范围，不授予功能权限。 */
public interface DataScopeQuery {
    /**
     * 计算有效成员角色的并集，缺失或未启用的范围不提供授权。
     * @param tenantId 当前租户
     * @param accountId 已认证账号
     * @return 租户内可见的所有者范围
     */
    Scope resolveScope(String tenantId, Long accountId);

    record Scope(boolean all, Set<Long> owners) {
        public Scope {
            owners = Set.copyOf(owners);
        }
    }
}
