package com.eagle.system.userrole.interfaces.dto.request;

import com.eagle.system.userrole.application.command.UpdateRoleCommand;
import jakarta.validation.constraints.Size;

/**
 * 更新角色请求
 * <p>
 * 字段为 null 表示「不修改」。
 */
public record UpdateRoleRequest(

        @Size(max = 64)
        String roleName,

        @Size(max = 255)
        String roleDesc,

        Integer sortOrder
) {
    /** 转换为应用层更新角色命令。 */
    public UpdateRoleCommand toCommand() {
        return new UpdateRoleCommand(roleName, roleDesc, sortOrder);
    }
}
