package com.eagle.system.operations.infrastructure.adapter;

import com.eagle.system.log.application.query.LogQueries;
import com.eagle.system.log.application.query.LogSummaryItem;
import com.eagle.system.log.application.query.LoginTrendItem;
import com.eagle.system.operations.domain.port.LogStatisticsPort;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("LogStatisticsAdapter")
class LogStatisticsAdapterTest {

    @Mock
    private LogQueries logQueries;

    @InjectMocks
    private LogStatisticsAdapter adapter;

    @Test
    @DisplayName("应将 LogQueries 查询结果翻译为 operations 端口模型")
    void shouldTranslateLogQueriesToOperationsModel() {
        LocalDate day = LocalDate.of(2026, 12, 8);
        when(logQueries.countsForDay(day)).thenReturn(new LogQueries.DailyCounts(10, 5, 100, 2));
        when(logQueries.getLoginTrend(7)).thenReturn(List.of(new LoginTrendItem("2026-12-08", 10)));
        when(logQueries.getLogSummary()).thenReturn(List.of(new LogSummaryItem("LOGIN", 10)));

        assertThat(adapter.countsForDay(day)).isEqualTo(new LogStatisticsPort.DailyLogCounts(10, 5, 100, 2));
        assertThat(adapter.getLoginTrend(7)).containsExactly(new LogStatisticsPort.LoginTrendPoint("2026-12-08", 10));
        assertThat(adapter.getLogSummary()).containsExactly(new LogStatisticsPort.LogTypeCount("LOGIN", 10));
    }
}
