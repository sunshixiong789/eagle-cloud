package com.eagle.system.operations.application.service;

import com.eagle.system.operations.domain.port.LogStatisticsPort;
import com.eagle.system.operations.domain.port.UserRoleStatisticsPort;
import com.eagle.system.operations.interfaces.dto.response.DashboardStatsResponse;
import com.eagle.system.operations.interfaces.dto.response.LogSummaryResponse;
import com.eagle.system.operations.interfaces.dto.response.LoginTrendResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 仪表盘应用服务
 *
 * @author sunshixiong
 */
@Service
@RequiredArgsConstructor
public class DashboardApplicationService {

    private final UserRoleStatisticsPort userRoleStatistics;
    private final LogStatisticsPort logStatistics;
    private final MonitorApplicationService monitorApplicationService;

    /**
     * 获取仪表盘统计卡片数据
     *
     * @return 统计数据
     */
    // Redis 中的旧看板快照含 base 包名，滚动升级期间按键区分响应类型。
    // 不在外层开启只读事务：本方法聚合了远程在线会话与 auth 账号计数查询，各本地查询自行管理短事务。
    @Cacheable(value = "DASHBOARD_STATS", key = "'v2'")
    public DashboardStatsResponse getStats() {
        LocalDate today = LocalDate.now();
        LocalDateTime sevenDaysAgo = today.minusDays(7).atStartOfDay();

        var logCounts = logStatistics.countsForDay(today);
        long todayLogins = logCounts.logins();
        long yesterdayLogins = logCounts.previousDayLogins();
        // 昨日为0时，视为增长100%；否则计算百分比变化，保留一位小数
        double vsYesterday = yesterdayLogins == 0 ? 100.0
                : Math.round((todayLogins - yesterdayLogins) * 1000.0 / yesterdayLogins) / 10.0;

        var counts = userRoleStatistics.countSince(sevenDaysAgo);
        return new DashboardStatsResponse(
                counts.users(),
                counts.newUsers(),
                counts.roles(),
                counts.enabledRoles(),
                todayLogins,
                vsYesterday,
                logCounts.total(),
                logCounts.exceptions(),
                monitorApplicationService.countOnlineUsers());
    }

    public List<LoginTrendResponse> getLoginTrend(int days) {
        return logStatistics.getLoginTrend(days).stream()
                .map(point -> new LoginTrendResponse(point.date(), point.count()))
                .toList();
    }

    public List<LogSummaryResponse> getLogSummary() {
        return logStatistics.getLogSummary().stream()
                .map(item -> new LogSummaryResponse(item.logType(), item.count()))
                .toList();
    }
}
