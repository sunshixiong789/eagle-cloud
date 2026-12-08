package com.eagle.auth.core.domain.port;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.jspecify.annotations.Nullable;

import java.time.LocalDateTime;

/**
 * 在线用户信息（用于 Redis 存储和跨模块传递）。
 *
 * @param tokenId        JWT JTI，唯一标识一次 token
 * @param userId         认证账号 ID（历史字段名为 userId，实际用于 accountId 在线索引，可能为 null）
 * @param username       登录用户名
 * @param ip             客户端 IP 地址
 * @param loginTime      登录时间
 * @param lastActiveTime 最后活跃时间
 * @param browser        浏览器类型
 * @param os             操作系统
 * @param expiresIn      token 有效期（秒），用于 Redis TTL
 * @param tenantId       会话所属租户 ID（单租户模式或未绑定租户时为 {@code null}）
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record OnlineUserInfo(
        String tokenId,
        @Nullable Long userId,
        String username,
        String ip,
        LocalDateTime loginTime,
        LocalDateTime lastActiveTime,
        String browser,
        String os,
        long expiresIn,
        @Nullable String tenantId
) {

    /**
     * 兼容构造器（默认无租户字段）。
     */
    public OnlineUserInfo(
            String tokenId,
            @Nullable Long userId,
            String username,
            String ip,
            LocalDateTime loginTime,
            LocalDateTime lastActiveTime,
            String browser,
            String os,
            long expiresIn) {
        this(tokenId, userId, username, ip, loginTime, lastActiveTime, browser, os, expiresIn, null);
    }
}
