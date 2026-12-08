package com.eagle.system.userrole.interfaces.dto.response;

import com.eagle.system.userrole.application.dto.AssignedRoleView;
import org.jspecify.annotations.Nullable;

/**
 * 用户已分配角色响应 DTO
 *
 * @param id       角色 ID
 * @param roleName 角色名称
 * @param roleCode 角色标识
 * @param status   角色状态：ENABLE（启用）或 DISABLE（禁用）
 * @author sunshixiong
 */
public record AssignedRoleResponse(
        Long id,
        String roleName,
        String roleCode,
        @Nullable String status
) {
    /** 从应用层已分配角色视图构造响应对象。 */
    public static AssignedRoleResponse of(AssignedRoleView view) {
        return new AssignedRoleResponse(view.id(), view.roleName(), view.roleCode(), view.status());
    }
}
