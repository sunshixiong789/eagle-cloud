package com.eagle.system.userrole.application.dto;

import org.jspecify.annotations.Nullable;

/**
 * 用户已分配角色视图。
 *
 * @param id       角色 ID
 * @param roleName 角色名称
 * @param roleCode 角色标识
 * @param status   角色状态：ENABLE（启用）或 DISABLE（禁用）
 */
public record AssignedRoleView(
        Long id,
        String roleName,
        String roleCode,
        @Nullable String status
) {
}
