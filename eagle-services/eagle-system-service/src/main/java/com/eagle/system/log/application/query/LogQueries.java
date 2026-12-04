package com.eagle.system.log.application.query;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 日志模块对外只读统计查询接口。
 *
 * <p>通过 Spring Modulith Named Interface 向运维与用户角色等模块暴露只读登录及日志汇总查询契约。</p>
 */
public interface LogQueries {

    /**
     * 单日日志与登录统计快照。
     *
     * @param logins            当日登录日志数
     * @param previousDayLogins 前一日登录日志数
     * @param total             当日全部日志数
     * @param exceptions        当日异常日志数
     */
    record DailyCounts(long logins, long previousDayLogins, long total, long exceptions) {}

    /**
     * 统计指定日期的登录、前日登录、总日志及异常日志数量。
     *
     * @param day 目标统计日期
     * @return 单日日志统计快照
     */
    DailyCounts countsForDay(LocalDate day);

    /**
     * 查询近 N 天的每日登录趋势。
     *
     * @param days 统计天数（实现将有效范围限制在 {@code [1, 90]}，无登录记录的日期补 0）
     * @return 按日期升序排列的每日登录趋势列表
     */
    List<LoginTrendItem> getLoginTrend(int days);

    /**
     * 统计今日各日志类型的数量分布。
     *
     * @return 今日日志类型分布列表
     */
    List<LogSummaryItem> getLogSummary();

    /**
     * 查询指定用户最近一次成功登录的时间。
     *
     * @param username 登录用户名
     * @return 最近一次成功登录时间；无成功记录时返回 {@link Optional#empty()}
     */
    Optional<LocalDateTime> latestSuccessfulLogin(String username);

    /**
     * 批量查询多个用户最近一次成功登录的时间。
     *
     * @param usernames 登录用户名集合
     * @return 用户名到最近成功登录时间的映射（无记录的用户名不包含在结果中）
     */
    Map<String, LocalDateTime> latestSuccessfulLogins(Set<String> usernames);
}
