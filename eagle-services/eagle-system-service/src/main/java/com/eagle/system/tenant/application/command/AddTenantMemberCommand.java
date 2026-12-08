package com.eagle.system.tenant.application.command;

import java.util.Set;

/**
 * 添加租户成员命令。
 *
 * @param accountId 认证账号 ID
 * @param roleIds   初始分配的角色 ID 集合
 * @param owner     是否为租户拥有者
 */
public record AddTenantMemberCommand(
        Long accountId,
        Set<Long> roleIds,
        boolean owner
) {

    public AddTenantMemberCommand {
        roleIds = roleIds == null ? Set.of() : Set.copyOf(roleIds);
    }
}
