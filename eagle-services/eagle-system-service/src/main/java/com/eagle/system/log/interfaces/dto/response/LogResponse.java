package com.eagle.system.log.interfaces.dto.response;

import org.jspecify.annotations.Nullable;

import java.time.LocalDateTime;

public record LogResponse(
        Long id,
        String logType,
        String title,
        @Nullable Long userId,
        @Nullable String username,
        @Nullable String remoteAddr,
        @Nullable String userAgent,
        @Nullable String requestUri,
        @Nullable String method,
        @Nullable String params,
        @Nullable String result,
        @Nullable Long time,
        @Nullable String exception,
        @Nullable String serviceId,
        String status,
        LocalDateTime createTime
) {
}
