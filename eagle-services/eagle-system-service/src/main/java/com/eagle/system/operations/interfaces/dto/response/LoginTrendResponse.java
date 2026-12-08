package com.eagle.system.operations.interfaces.dto.response;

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
}
