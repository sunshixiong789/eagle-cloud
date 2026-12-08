package com.eagle.system.userrole.application.command;

import org.jspecify.annotations.Nullable;

/**
 * 创建角色命令。
 *
 * @param roleName  角色名称
 * @param roleCode  角色标识
 * @param roleDesc  角色描述
 * @param sortOrder 排序值
 */
public record CreateRoleCommand(
        String roleName,
        String roleCode,
        @Nullable String roleDesc,
        Integer sortOrder
) {
}
