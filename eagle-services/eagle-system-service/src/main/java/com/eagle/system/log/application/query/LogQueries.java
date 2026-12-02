package com.eagle.system.log.application.query;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface LogQueries {

    record DailyCounts(long logins, long previousDayLogins, long total, long exceptions) {}

    DailyCounts countsForDay(LocalDate day);

    List<LoginTrendItem> getLoginTrend(int days);

    List<LogSummaryItem> getLogSummary();

    Optional<LocalDateTime> latestSuccessfulLogin(String username);
}
