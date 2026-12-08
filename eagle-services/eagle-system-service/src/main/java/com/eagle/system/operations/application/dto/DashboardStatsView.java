package com.eagle.system.operations.application.dto;

/**
 * 仪表盘统计读模型（用于应用层缓存与控制器响应映射）。
 */
public record DashboardStatsView(
        long userCount,
        long userCountLast7Days,
        long roleCount,
        long roleEnabledCount,
        long todayLoginCount,
        double todayLoginVsYesterday,
        long todayLogCount,
        long todayExceptionCount,
        long onlineUserCount
) {
}
