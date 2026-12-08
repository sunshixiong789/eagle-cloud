package com.eagle.system.tenant.interfaces.dto.request;

import com.eagle.system.tenant.application.command.UpdateTenantCommand;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.jspecify.annotations.Nullable;

import java.time.LocalDateTime;

/**
 * 更新租户信息请求。
 *
 * @param name         新租户名称（可选）
 * @param domain       新自定义域名（可选）
 * @param contactName  新联系人姓名（可选）
 * @param contactPhone 新联系人电话（可选）
 * @param expireTime   新到期时间（可选）
 * @param maxMembers   新最大成员配额（可选）
 */
public record UpdateTenantRequest(
        @Nullable
        @Size(max = 128, message = "租户名称长度不能超过 128")
        String name,

        @Nullable
        @Size(max = 128, message = "自定义域名长度不能超过 128")
        String domain,

        @Nullable
        @Size(max = 64, message = "联系人姓名长度不能超过 64")
        String contactName,

        @Nullable
        @Size(max = 20, message = "联系人电话长度不能超过 20")
        String contactPhone,

        @Nullable
        LocalDateTime expireTime,

        @Nullable
        @Positive(message = "最大成员配额必须为正数")
        Integer maxMembers
) {

    /**
     * 转换为应用层更新租户命令。
     *
     * @return 更新租户命令
     */
    public UpdateTenantCommand toCommand() {
        return new UpdateTenantCommand(name, domain, contactName, contactPhone, expireTime, maxMembers);
    }
}
