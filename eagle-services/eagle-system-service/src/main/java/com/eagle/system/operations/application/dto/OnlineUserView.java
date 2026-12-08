package com.eagle.system.operations.application.dto;

import java.time.LocalDateTime;

/**
 * 在线用户会话读模型。
 */
public record OnlineUserView(
        String tokenId,
        Long userId,
        String username,
        String ip,
        LocalDateTime loginTime,
        LocalDateTime lastActiveTime,
        String browser,
        String os
) {
}
