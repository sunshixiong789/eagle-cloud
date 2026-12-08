package com.eagle.system.userrole.application.command;

import org.jspecify.annotations.Nullable;

/**
 * 更新角色命令（字段为 {@code null} 表示不修改）。
 *
 * @param roleName  角色名称
 * @param roleDesc  角色描述
 * @param sortOrder 排序值
 */
public record UpdateRoleCommand(
        @Nullable String roleName,
        @Nullable String roleDesc,
        @Nullable Integer sortOrder
) {
}
