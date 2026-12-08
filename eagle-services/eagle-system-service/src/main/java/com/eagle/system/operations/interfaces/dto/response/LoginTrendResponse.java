package com.eagle.system.operations.interfaces.dto.response;

import com.eagle.system.operations.domain.port.LogStatisticsPort;

/**
 * 仪表盘每日登录趋势响应。
 *
 * @param date  日期（yyyy-MM-dd）
 * @param count 当日登录次数
 */
public record LoginTrendResponse(
        String date,
        long count
) {
    /** 从端口趋势数据点构造响应。 */
    public static LoginTrendResponse of(LogStatisticsPort.LoginTrendPoint point) {
        return new LoginTrendResponse(point.date(), point.count());
    }
}
