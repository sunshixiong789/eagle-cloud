package com.eagle.system.userrole.interfaces.dto.request;

import com.eagle.system.userrole.application.command.CreateRoleCommand;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record CreateRoleRequest(

        @NotBlank(message = "角色名称不能为空")
        @Size(max = 64)
        String roleName,

        @NotBlank(message = "角色标识不能为空")
        @Size(max = 64)
        String roleCode,

        @Size(max = 255)
        String roleDesc,

        @NotNull(message = "排序值不能为空")
        Integer sortOrder
) {
    /** 转换为应用层创建角色命令。 */
    public CreateRoleCommand toCommand() {
        return new CreateRoleCommand(roleName, roleCode, roleDesc, sortOrder);
    }
}
