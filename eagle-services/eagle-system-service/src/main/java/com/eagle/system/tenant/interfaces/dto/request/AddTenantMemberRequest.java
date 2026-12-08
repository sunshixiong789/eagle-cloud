package com.eagle.system.tenant.interfaces.dto.request;

import com.eagle.system.tenant.application.command.AddTenantMemberCommand;
import jakarta.validation.constraints.NotNull;
import org.jspecify.annotations.Nullable;

import java.util.Set;

/**
 * 添加租户成员请求。
 *
 * @param accountId 认证账号 ID
 * @param roleIds   初始分配角色 ID 集合（可选）
 * @param owner     是否为租户拥有者
 */
public record AddTenantMemberRequest(
        @NotNull(message = "账号 ID 不能为空")
        Long accountId,

        @Nullable
        Set<Long> roleIds,

        boolean owner
) {

    /**
     * 转换为应用层添加成员命令。
     *
     * @return 添加租户成员命令
     */
    public AddTenantMemberCommand toCommand() {
        return new AddTenantMemberCommand(accountId, roleIds == null ? Set.of() : roleIds, owner);
    }
}
