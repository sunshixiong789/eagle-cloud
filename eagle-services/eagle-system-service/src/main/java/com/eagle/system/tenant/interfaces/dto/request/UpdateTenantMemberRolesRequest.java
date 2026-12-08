package com.eagle.system.tenant.interfaces.dto.request;

import com.eagle.system.tenant.application.command.UpdateTenantMemberRolesCommand;
import jakarta.validation.constraints.NotNull;
import org.jspecify.annotations.Nullable;

import java.util.Set;

/**
 * 更新租户成员角色与 Owner 身份请求。
 *
 * @param roleIds 角色 ID 集合
 * @param owner   Owner 标识（可选，{@code null} 表示不修改）
 */
public record UpdateTenantMemberRolesRequest(
        @NotNull(message = "角色集合不能为空")
        Set<Long> roleIds,

        @Nullable
        Boolean owner
) {

    /**
     * 转换为应用层更新成员角色命令。
     *
     * @return 更新成员角色命令
     */
    public UpdateTenantMemberRolesCommand toCommand() {
        return new UpdateTenantMemberRolesCommand(roleIds, owner);
    }
}
