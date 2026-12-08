package com.eagle.system.log.application.dto;

import org.jspecify.annotations.Nullable;

/**
 * 登录日志列表项读模型。
 */
public record LoginLogItemView(
        Long id,
        @Nullable Long userId,
        @Nullable String username,
        @Nullable String ip,
        String browser,
        String os,
        String status,
        @Nullable String loginTime,
        @Nullable String failReason
) {
}
