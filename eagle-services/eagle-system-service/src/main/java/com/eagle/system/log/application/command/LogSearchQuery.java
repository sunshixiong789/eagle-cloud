package com.eagle.system.log.application.command;

import org.jspecify.annotations.Nullable;

import java.time.LocalDateTime;

/**
 * 系统日志检索条件。
 */
public record LogSearchQuery(
        @Nullable String logType,
        @Nullable String status,
        @Nullable String username,
        @Nullable String requestUri,
        @Nullable String remoteAddr,
        @Nullable LocalDateTime startTime,
        @Nullable LocalDateTime endTime
) {
}
