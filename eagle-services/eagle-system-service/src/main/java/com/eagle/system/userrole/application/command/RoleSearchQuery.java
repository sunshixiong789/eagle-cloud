package com.eagle.system.userrole.application.command;

import com.eagle.system.userrole.domain.model.enums.RoleStatus;
import org.jspecify.annotations.Nullable;

/**
 * 角色条件查询参数。
 *
 * @param roleName 角色名称（模糊匹配）
 * @param roleCode 角色标识（精确匹配）
 * @param status   角色状态
 */
public record RoleSearchQuery(
        @Nullable String roleName,
        @Nullable String roleCode,
        @Nullable RoleStatus status
) {
}
