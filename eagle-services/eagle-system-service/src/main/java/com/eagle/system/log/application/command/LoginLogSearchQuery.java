package com.eagle.system.log.application.command;

import org.jspecify.annotations.Nullable;

import java.time.LocalDateTime;

/**
 * 登录日志检索条件。
 */
public record LoginLogSearchQuery(
        @Nullable String username,
        @Nullable String ip,
        @Nullable String status,
        @Nullable LocalDateTime startTime,
        @Nullable LocalDateTime endTime
) {
}
