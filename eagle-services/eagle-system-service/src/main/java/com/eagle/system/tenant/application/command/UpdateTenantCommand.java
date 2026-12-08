package com.eagle.system.tenant.application.command;

import org.jspecify.annotations.Nullable;

import java.time.LocalDateTime;

/**
 * 更新租户基础信息与配额命令。
 *
 * @param name         新租户名称（{@code null} 表示保持不变）
 * @param domain       新自定义域名（{@code null} 表示保持不变）
 * @param contactName  新联系人姓名（{@code null} 表示保持不变）
 * @param contactPhone 新联系人电话（{@code null} 表示保持不变）
 * @param expireTime   新到期时间（{@code null} 表示保持不变）
 * @param maxMembers   新最大成员配额（{@code null} 表示保持不变）
 */
public record UpdateTenantCommand(
        @Nullable String name,
        @Nullable String domain,
        @Nullable String contactName,
        @Nullable String contactPhone,
        @Nullable LocalDateTime expireTime,
        @Nullable Integer maxMembers
) {
}
