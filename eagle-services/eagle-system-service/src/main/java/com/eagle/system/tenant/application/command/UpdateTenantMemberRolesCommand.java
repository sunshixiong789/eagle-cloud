package com.eagle.system.tenant.application.command;

import org.jspecify.annotations.Nullable;

import java.util.Set;

/**
 * 更新租户成员角色与 Owner 身份命令。
 *
 * @param roleIds 新角色 ID 集合
 * @param owner   新的 Owner 标识（{@code null} 表示保持不变）
 */
public record UpdateTenantMemberRolesCommand(
        Set<Long> roleIds,
        @Nullable Boolean owner
) {

    public UpdateTenantMemberRolesCommand {
        roleIds = roleIds == null ? Set.of() : Set.copyOf(roleIds);
    }
}
