package com.eagle.system.operations.interfaces.dto.response;

import com.eagle.system.operations.domain.port.LogStatisticsPort;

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
    /** 从端口日志类型计数构造响应。 */
    public static LogSummaryResponse of(LogStatisticsPort.LogTypeCount item) {
        return new LogSummaryResponse(item.logType(), item.count());
    }
}
