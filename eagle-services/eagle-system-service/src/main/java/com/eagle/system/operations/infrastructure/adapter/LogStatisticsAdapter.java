package com.eagle.system.operations.infrastructure.adapter;

import com.eagle.system.log.application.query.LogQueries;
import com.eagle.system.operations.domain.port.LogStatisticsPort;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.List;

@Component
@RequiredArgsConstructor
class LogStatisticsAdapter implements LogStatisticsPort {

    private final LogQueries logQueries;

    @Override
    public DailyLogCounts countsForDay(LocalDate day) {
        LogQueries.DailyCounts counts = logQueries.countsForDay(day);
        return new DailyLogCounts(
                counts.logins(),
                counts.previousDayLogins(),
                counts.total(),
                counts.exceptions());
    }

    @Override
    public List<LoginTrendPoint> getLoginTrend(int days) {
        return logQueries.getLoginTrend(days).stream()
                .map(item -> new LoginTrendPoint(item.date(), item.count()))
                .toList();
    }

    @Override
    public List<LogTypeCount> getLogSummary() {
        return logQueries.getLogSummary().stream()
                .map(item -> new LogTypeCount(item.logType(), item.count()))
                .toList();
    }
}
