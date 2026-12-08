package com.eagle.system.operations.interfaces.dto.response;

/**
 * 仪表盘今日日志类型分布响应。
 *
 * @param logType 日志类型名称
 * @param count   该类型日志数量
 */
public record LogSummaryResponse(
        String logType,
        long count
) {
}
