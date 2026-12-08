package com.eagle.system.operations.domain.port;

import java.time.LocalDate;
import java.util.List;

/**
 * 运维模块日志统计查询端口（Driven Port）。
 *
 * <p>通过防腐层隔离日志域只读查询契约，避免运维应用层与接口层直接耦合日志模块类型。</p>
 */
public interface LogStatisticsPort {

    /**
     * 单日日志与登录统计快照。
     *
     * @param logins            当日登录日志数
     * @param previousDayLogins 前一日登录日志数
     * @param total             当日全部日志数
     * @param exceptions        当日异常日志数
     */
    record DailyLogCounts(long logins, long previousDayLogins, long total, long exceptions) {
    }

    /**
     * 单日登录趋势数据点。
     *
     * @param date  日期字符串（yyyy-MM-dd）
     * @param count 登录次数
     */
    record LoginTrendPoint(String date, long count) {
    }

    /**
     * 单类日志数量统计项。
     *
     * @param logType 日志类型编码
     * @param count   日志数量
     */
    record LogTypeCount(String logType, long count) {
    }

    /**
     * 统计指定日期的登录、前日登录、总日志与异常日志数。
     *
     * @param day 目标统计日期
     * @return 单日日志统计快照
     */
    DailyLogCounts countsForDay(LocalDate day);

    /**
     * 查询近 N 天的每日登录趋势。
     *
     * @param days 统计天数
     * @return 按日期升序排列的每日登录趋势列表
     */
    List<LoginTrendPoint> getLoginTrend(int days);

    /**
     * 统计今日各日志类型的数量分布。
     *
     * @return 今日日志类型分布列表
     */
    List<LogTypeCount> getLogSummary();
}
