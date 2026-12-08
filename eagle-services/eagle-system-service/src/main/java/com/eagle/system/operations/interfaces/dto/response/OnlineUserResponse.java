package com.eagle.system.operations.interfaces.dto.response;

import com.eagle.system.operations.application.dto.OnlineUserView;
import org.jspecify.annotations.Nullable;

import java.time.LocalDateTime;

/**
 * 在线用户响应
 *
 * @param tokenId        JWT JTI，唯一标识本次 token
 * @param userId         用户 ID
 * @param username       登录用户名
 * @param ip             客户端 IP
 * @param loginTime      登录时间
 * @param lastActiveTime 最后活跃时间
 * @param browser        浏览器类型
 * @param os             操作系统
 */
public record OnlineUserResponse(
        String tokenId,
        @Nullable Long userId,
        String username,
        String ip,
        LocalDateTime loginTime,
        LocalDateTime lastActiveTime,
        String browser,
        String os
) {
    /** 从应用层在线用户视图构造响应。 */
    public static OnlineUserResponse of(OnlineUserView view) {
        return new OnlineUserResponse(
                view.tokenId(),
                view.userId(),
                view.username(),
                view.ip(),
                view.loginTime(),
                view.lastActiveTime(),
                view.browser(),
                view.os()
        );
    }
}
