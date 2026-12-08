package com.eagle.system.tenant.interfaces.dto.request;

import com.eagle.system.tenant.application.command.CreateTenantCommand;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.jspecify.annotations.Nullable;

import java.time.LocalDateTime;

/**
 * 创建租户请求。
 *
 * @param tenantId       租户业务编码
 * @param name           租户名称
 * @param domain         自定义域名（可选）
 * @param contactName    联系人姓名（可选）
 * @param contactPhone   联系人电话（可选）
 * @param expireTime     到期时间（可选）
 * @param maxMembers     最大成员配额（可选）
 * @param ownerAccountId 初始所有者账号 ID（可选）
 */
public record CreateTenantRequest(
        @NotBlank(message = "租户编码不能为空")
        @Size(max = 64, message = "租户编码长度不能超过 64")
        String tenantId,

        @NotBlank(message = "租户名称不能为空")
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
        Integer maxMembers,

        @Nullable
        Long ownerAccountId
) {

    /**
     * 转换为应用层创建租户命令。
     *
     * @return 创建租户命令
     */
    public CreateTenantCommand toCommand() {
        return new CreateTenantCommand(
                tenantId,
                name,
                domain,
                contactName,
                contactPhone,
                expireTime,
                maxMembers,
                ownerAccountId
        );
    }
}
