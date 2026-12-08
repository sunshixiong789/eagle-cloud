package com.eagle.system.operations.application.service;

import com.eagle.system.operations.application.dto.DashboardStatsView;
import com.eagle.system.operations.domain.port.LogStatisticsPort;
import com.eagle.system.operations.domain.port.UserRoleStatisticsPort;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DashboardApplicationServiceTest {

    @Mock
    UserRoleStatisticsPort userRoleStatistics;
    @Mock
    LogStatisticsPort logStatistics;
    @Mock
    MonitorApplicationService monitorApplicationService;
    @InjectMocks
    DashboardApplicationService service;

    @Nested
    @DisplayName("getStats")
    class GetStats {
        @Test
        @DisplayName("看板汇总用户、角色、日志和在线人数")
        void shouldAggregate() {
            when(userRoleStatistics.countSince(any())).thenReturn(new UserRoleStatisticsPort.Counts(50, 5, 8, 6));
            // today=20 vs yesterday=10 → +100.0%
            when(logStatistics.countsForDay(any())).thenReturn(new LogStatisticsPort.DailyLogCounts(20, 10, 200, 1));
            when(monitorApplicationService.countOnlineUsers()).thenReturn(3L);

            DashboardStatsView stats = service.getStats();

            assertEquals(50L, stats.userCount());
            assertEquals(5L, stats.userCountLast7Days());
            assertEquals(8L, stats.roleCount());
            assertEquals(6L, stats.roleEnabledCount());
            assertEquals(20L, stats.todayLoginCount());
            assertEquals(100.0, stats.todayLoginVsYesterday());
            assertEquals(200L, stats.todayLogCount());
            assertEquals(1L, stats.todayExceptionCount());
            assertEquals(3L, stats.onlineUserCount());
        }

        @Test
        @DisplayName("昨日无登录时保留原增长率口径")
        void shouldHandleZeroYesterday() {
            when(userRoleStatistics.countSince(any())).thenReturn(new UserRoleStatisticsPort.Counts(0, 0, 0, 0));
            when(logStatistics.countsForDay(any())).thenReturn(new LogStatisticsPort.DailyLogCounts(5, 0, 0, 0));
            when(monitorApplicationService.countOnlineUsers()).thenReturn(0L);

            DashboardStatsView stats = service.getStats();
            assertEquals(100.0, stats.todayLoginVsYesterday());
            assertEquals(0L, stats.onlineUserCount());
        }

        @Test
        @DisplayName("getStats 不应开启外层数据库事务，避免跨服务调用占用数据库连接")
        void shouldNotDeclareTransactionOnGetStats() throws NoSuchMethodException {
            var method = DashboardApplicationService.class.getMethod("getStats");
            assertFalse(method.isAnnotationPresent(Transactional.class));
        }

        @Test
        @DisplayName("登录趋势与日志分布应返回端口数据视图")
        void shouldReturnTrendAndSummaryViews() {
            var trend = List.of(new LogStatisticsPort.LoginTrendPoint("2026-12-08", 4));
            var summary = List.of(new LogStatisticsPort.LogTypeCount("LOGIN", 12));
            when(logStatistics.getLoginTrend(7)).thenReturn(trend);
            when(logStatistics.getLogSummary()).thenReturn(summary);

            assertEquals(trend, service.getLoginTrend(7));
            assertEquals(summary, service.getLogSummary());
        }
    }
}
