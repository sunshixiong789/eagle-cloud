package com.eagle.system.tenant.application.command;

import org.jspecify.annotations.Nullable;

import java.time.LocalDateTime;

/**
 * 创建租户命令。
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
public record CreateTenantCommand(
        String tenantId,
        String name,
        @Nullable String domain,
        @Nullable String contactName,
        @Nullable String contactPhone,
        @Nullable LocalDateTime expireTime,
        @Nullable Integer maxMembers,
        @Nullable Long ownerAccountId
) {
}
