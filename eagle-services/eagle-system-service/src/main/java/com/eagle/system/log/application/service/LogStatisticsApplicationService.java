package com.eagle.system.log.application.service;

import com.eagle.system.log.application.query.LogQueries;
import com.eagle.system.log.application.query.LogSummaryItem;
import com.eagle.system.log.application.query.LoginTrendItem;
import com.eagle.system.log.domain.model.enums.LogStatus;
import com.eagle.system.log.domain.model.enums.LogType;
import com.eagle.system.log.domain.repository.LogRepository;
import com.eagle.system.log.domain.repository.LoginTrendProjection;
import com.eagle.system.log.domain.repository.UsernameLatestLoginProjection;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@Transactional(readOnly = true)
@RequiredArgsConstructor
class LogStatisticsApplicationService implements LogQueries {

    private static final int MAX_TREND_DAYS = 90;

    private final LogRepository logRepository;

    @Override
    public DailyCounts countsForDay(LocalDate day) {
        LocalDateTime start = day.atStartOfDay();
        LocalDateTime end = start.plusDays(1);
        return new DailyCounts(
                logRepository.countByLogTypeAndPeriod(LogType.LOGIN, start, end),
                logRepository.countByLogTypeAndPeriod(LogType.LOGIN, start.minusDays(1), start),
                logRepository.countByPeriod(start, end),
                logRepository.countByLogTypeAndPeriod(LogType.EXCEPTION, start, end));
    }

    @Override
    public Optional<LocalDateTime> latestSuccessfulLogin(String username) {
        return logRepository.findLatestCreateTimeByUsernameAndLogTypeAndStatus(username, LogType.LOGIN, LogStatus.SUCCESS);
    }

    @Override
    public Map<String, LocalDateTime> latestSuccessfulLogins(Set<String> usernames) {
        if (usernames == null || usernames.isEmpty()) {
            return Map.of();
        }
        List<UsernameLatestLoginProjection> rows =
                logRepository.findLatestCreateTimeByUsernameInAndLogTypeAndStatus(
                        usernames, LogType.LOGIN, LogStatus.SUCCESS);
        Map<String, LocalDateTime> result = new LinkedHashMap<>();
        for (UsernameLatestLoginProjection row : rows) {
            if (row.getUsername() != null && row.getLatestLoginAt() != null) {
                result.put(row.getUsername(), row.getLatestLoginAt());
            }
        }
        return result;
    }

    /**
     * 获取近 N 天登录趋势数据
     *
     * @param days 天数，最大 90 天
     * @return 每日登录趋势列表（按日期升序）
     */
    @Override
    public List<LoginTrendItem> getLoginTrend(int days) {
        int safeDays = Math.min(Math.max(days, 1), MAX_TREND_DAYS);
        LocalDate endDate = LocalDate.now();
        LocalDate startDate = endDate.minusDays(safeDays - 1);

        List<LoginTrendProjection> projections = logRepository.findLoginTrendByPeriod(
                LogType.LOGIN,
                startDate.atStartOfDay(),
                endDate.plusDays(1).atStartOfDay());

        // 补齐无登录记录的日期。
        Map<LocalDate, Long> byDate = projections.stream()
                .collect(Collectors.toMap(
                        LoginTrendProjection::getDate,
                        LoginTrendProjection::getCount));

        List<LoginTrendItem> trend = new ArrayList<>(safeDays);
        for (int i = 0; i < safeDays; i++) {
            LocalDate date = startDate.plusDays(i);
            trend.add(new LoginTrendItem(date.toString(), byDate.getOrDefault(date, 0L)));
        }
        return trend;
    }

    /**
     * 获取今日日志类型分布
     *
     * @return 日志类型统计列表
     */
    @Override
    public List<LogSummaryItem> getLogSummary() {
        LocalDateTime todayStart = LocalDate.now().atStartOfDay();
        return logRepository.findLogSummaryByPeriod(todayStart, todayStart.plusDays(1))
                .stream()
                .map(p -> new LogSummaryItem(p.getLogType().name(), p.getCount()))
                .toList();
    }
}
