package com.eagle.system.log.interfaces.dto.response;

import com.eagle.system.log.domain.model.SysLog;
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
    /** 从系统日志实体构造响应对象。 */
    public static LogResponse of(SysLog log) {
        return new LogResponse(
                log.getId(),
                log.getLogType().name(),
                log.getTitle(),
                log.getUserId(),
                log.getUsername(),
                log.getRemoteAddr(),
                log.getUserAgent(),
                log.getRequestUri(),
                log.getMethod(),
                log.getParams(),
                log.getResult(),
                log.getTime(),
                log.getException(),
                log.getServiceId(),
                log.getStatus().name(),
                log.getCreateTime());
    }
}
