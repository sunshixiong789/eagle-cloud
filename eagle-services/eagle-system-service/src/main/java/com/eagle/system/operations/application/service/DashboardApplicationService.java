package com.eagle.system.operations.application.service;

import com.eagle.system.operations.application.dto.DashboardStatsView;
import com.eagle.system.operations.domain.port.LogStatisticsPort;
import com.eagle.system.operations.domain.port.UserRoleStatisticsPort;
import com.eagle.common.util.CacheLoadBudget;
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

    private final CacheLoadBudget dashboardLoads = new CacheLoadBudget(2);

    private final UserRoleStatisticsPort userRoleStatistics;
    private final LogStatisticsPort logStatistics;
    private final MonitorApplicationService monitorApplicationService;

    /**
     * 获取仪表盘统计卡片数据
     *
     * @return 统计数据
     */
    // Redis 快照含应用层 DTO 类名，升级 key 至 v3 隔离旧缓存反序列化。
    // 不在外层开启只读事务：本方法聚合了远程在线会话与 auth 账号计数查询，各本地查询自行管理短事务。
    @Cacheable(value = "DASHBOARD_STATS", key = "'v3'")
    public DashboardStatsView getStats() {
        return dashboardLoads.load(() -> loadStats());
    }

    private DashboardStatsView loadStats() {
        LocalDate today = LocalDate.now();
        LocalDateTime sevenDaysAgo = today.minusDays(7).atStartOfDay();

        var logCounts = logStatistics.countsForDay(today);
        long todayLogins = logCounts.logins();
        long yesterdayLogins = logCounts.previousDayLogins();
        // 昨日为0时，视为增长100%；否则计算百分比变化，保留一位小数
        double vsYesterday = yesterdayLogins == 0 ? 100.0
                : Math.round((todayLogins - yesterdayLogins) * 1000.0 / yesterdayLogins) / 10.0;

        var counts = userRoleStatistics.countSince(sevenDaysAgo);
        return new DashboardStatsView(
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

    public List<LogStatisticsPort.LoginTrendPoint> getLoginTrend(int days) {
        return logStatistics.getLoginTrend(days);
    }

    public List<LogStatisticsPort.LogTypeCount> getLogSummary() {
        return logStatistics.getLogSummary();
    }
}
