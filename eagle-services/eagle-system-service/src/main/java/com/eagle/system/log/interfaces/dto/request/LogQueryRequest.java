package com.eagle.system.log.interfaces.dto.request;

import com.eagle.system.log.application.command.LogSearchQuery;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

import java.time.LocalDateTime;

/**
 * 日志查询请求
 *
 * @param logType    日志类型
 * @param status     日志状态
 * @param username   用户名
 * @param requestUri 请求 URI
 * @param remoteAddr 请求 IP（模糊匹配）
 * @param startTime  开始时间
 * @param endTime    结束时间
 * @author sunshixiong
 */
public record LogQueryRequest(

        @Nullable String logType,

        @Nullable String status,

        @Nullable String username,

        @Nullable String requestUri,

        @Schema(description = "请求IP（模糊匹配）")
        @Nullable String remoteAddr,

        @Nullable LocalDateTime startTime,

        @Nullable LocalDateTime endTime
) {
    /** 转换为应用层日志检索条件。 */
    public LogSearchQuery toQuery() {
        return new LogSearchQuery(logType, status, username, requestUri, remoteAddr, startTime, endTime);
    }
}
