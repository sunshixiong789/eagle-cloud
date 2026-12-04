package com.eagle.system.log.application.service;

import com.eagle.system.log.domain.model.enums.LogStatus;
import com.eagle.system.log.domain.model.enums.LogType;
import com.eagle.system.log.application.query.LogQueries;
import com.eagle.system.log.domain.repository.LogRepository;
import com.eagle.system.log.domain.repository.LoginTrendProjection;
import com.eagle.system.log.domain.repository.UsernameLatestLoginProjection;
import com.eagle.system.log.application.query.LoginTrendItem;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.mock;

@ExtendWith(MockitoExtension.class)
class LogStatisticsApplicationServiceTest {

    @Mock
    LogRepository logRepository;
    @InjectMocks
    LogStatisticsApplicationService service;

    @Test
    @DisplayName("按自然日统计今日总量和异常量，并以昨日登录量为对照")
    void shouldCountLogsWithinCalendarDay() {
        LocalDate day = LocalDate.of(2026, 12, 2);
        var start = day.atStartOfDay();
        var end = start.plusDays(1);
        when(logRepository.countByLogTypeAndPeriod(LogType.LOGIN, start, end)).thenReturn(20L);
        when(logRepository.countByLogTypeAndPeriod(LogType.LOGIN, start.minusDays(1), start)).thenReturn(10L);
        when(logRepository.countByPeriod(start, end)).thenReturn(200L);
        when(logRepository.countByLogTypeAndPeriod(LogType.EXCEPTION, start, end)).thenReturn(2L);

        var counts = service.countsForDay(day);

        assertEquals(new LogQueries.DailyCounts(20, 10, 200, 2), counts);
    }

    @Nested
    @DisplayName("getLoginTrend")
    class LoginTrend {
        @Test
        @DisplayName("应限制负数Days")
        void shouldClampNegativeDays() {
            when(logRepository.findLoginTrendByPeriod(any(), any(), any())).thenReturn(List.of());
            List<LoginTrendItem> trend = service.getLoginTrend(-5);
            assertEquals(1, trend.size());
        }

        @Test
        @DisplayName("应限制TooMany")
        void shouldClampTooMany() {
            when(logRepository.findLoginTrendByPeriod(any(), any(), any())).thenReturn(List.of());
            List<LoginTrendItem> trend = service.getLoginTrend(500);
            assertEquals(90, trend.size());
        }

        @Test
        @DisplayName("应填充Zeros")
        void shouldFillZeros() {
            when(logRepository.findLoginTrendByPeriod(any(), any(), any())).thenReturn(List.of());
            List<LoginTrendItem> trend = service.getLoginTrend(3);
            assertEquals(3, trend.size());
            assertEquals(0L, trend.get(0).count());
        }

        @Test
        @DisplayName("应保留ProjectionCounts")
        void shouldPreserveProjectionCounts() {
            LocalDate today = LocalDate.now();
            LoginTrendProjection p = mock(LoginTrendProjection.class);
            when(p.getDate()).thenReturn(today);
            when(p.getCount()).thenReturn(7L);
            when(logRepository.findLoginTrendByPeriod(any(), any(), any())).thenReturn(List.of(p));

            List<LoginTrendItem> trend = service.getLoginTrend(3);
            assertEquals(7L, trend.get(2).count());
        }
    }

    @Nested
    @DisplayName("latestSuccessfulLogins")
    class LatestSuccessfulLogins {
        @Test
        @DisplayName("空用户名集合直接返回空 Map 且不查库")
        void shouldReturnEmptyWhenUsernamesEmpty() {
            assertTrue(service.latestSuccessfulLogins(Set.of()).isEmpty());
            verifyNoInteractions(logRepository);
        }

        @Test
        @DisplayName("批量聚合最近成功登录时间并跳过空时间条目")
        void shouldAggregateLatestSuccessfulLogins() {
            LocalDateTime aliceTime = LocalDateTime.of(2026, 5, 20, 10, 0);
            UsernameLatestLoginProjection alice = mock(UsernameLatestLoginProjection.class);
            when(alice.getUsername()).thenReturn("alice");
            when(alice.getLatestLoginAt()).thenReturn(aliceTime);
            UsernameLatestLoginProjection bobNull = mock(UsernameLatestLoginProjection.class);
            when(bobNull.getUsername()).thenReturn("bob");
            when(bobNull.getLatestLoginAt()).thenReturn(null);
            when(logRepository.findLatestCreateTimeByUsernameInAndLogTypeAndStatus(
                    Set.of("alice", "bob"), LogType.LOGIN, LogStatus.SUCCESS))
                    .thenReturn(List.of(alice, bobNull));

            Map<String, LocalDateTime> result = service.latestSuccessfulLogins(Set.of("alice", "bob"));

            assertEquals(Map.of("alice", aliceTime), result);
        }
    }
}
