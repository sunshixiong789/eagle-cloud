package com.eagle.system.log.application.service;

import com.eagle.system.log.application.command.LogSearchQuery;
import com.eagle.system.log.application.command.LoginLogSearchQuery;
import com.eagle.system.log.application.dto.LoginLogItemView;
import com.eagle.system.log.application.dto.LoginLogStatsView;
import com.eagle.system.log.domain.model.SysLog;
import com.eagle.system.log.domain.model.enums.LogStatus;
import com.eagle.system.log.domain.model.enums.LogType;
import com.eagle.system.log.domain.repository.LogRepository;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;

@Service
@RequiredArgsConstructor
public class LoginLogQueryApplicationService {

    private static final Sort DEFAULT_LOGIN_LOG_SORT = Sort.by(
            Sort.Order.desc("createTime"),
            Sort.Order.desc("id"));

    private final LogApplicationService logApplicationService;
    private final LogRepository logRepository;

    @Transactional(readOnly = true)
    public LoginLogStatsView queryLoginLogs(LoginLogSearchQuery query, Pageable pageable) {
        LocalDateTime todayStart = LocalDate.now().atStartOfDay();
        LocalDateTime tomorrowStart = todayStart.plusDays(1);

        LogSearchQuery logQuery = new LogSearchQuery(
                LogType.LOGIN.name(),
                "FAIL".equals(query.status()) ? "FAILURE" : query.status(),
                query.username(),
                null,
                query.ip(),
                query.startTime(),
                query.endTime());

        long todayTotal = logRepository.countByLogTypeAndPeriod(LogType.LOGIN, todayStart, tomorrowStart);
        long todayFail = logRepository.countByLogTypeAndStatusAndPeriod(
                LogType.LOGIN, LogStatus.FAILURE, todayStart, tomorrowStart);
        long todayUniqueUsers = logRepository.countDistinctUsernameByLogTypeAndPeriod(
                LogType.LOGIN, todayStart, tomorrowStart);

        return new LoginLogStatsView(
                todayTotal,
                todayFail,
                todayUniqueUsers,
                logApplicationService.queryLogs(logQuery, withDefaultLoginLogSort(pageable))
                        .map(this::toLoginLogItem));
    }

    private static Pageable withDefaultLoginLogSort(Pageable pageable) {
        if (pageable.getSort().isSorted()) {
            return pageable;
        }
        return PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(), DEFAULT_LOGIN_LOG_SORT);
    }

    private LoginLogItemView toLoginLogItem(SysLog log) {
        return new LoginLogItemView(
                log.getId(),
                log.getUserId(),
                log.getUsername(),
                log.getRemoteAddr(),
                parseBrowser(log.getUserAgent()),
                parseOs(log.getUserAgent()),
                log.getStatus() == LogStatus.FAILURE ? "FAIL" : log.getStatus().name(),
                log.getCreateTime() != null ? log.getCreateTime().toString() : null,
                log.getException());
    }

    private String parseBrowser(@Nullable String ua) {
        if (ua == null) return "Unknown";
        if (ua.contains("Edg")) return "Edge";
        if (ua.contains("Chrome")) return "Chrome";
        if (ua.contains("Firefox")) return "Firefox";
        if (ua.contains("Safari")) return "Safari";
        return "Unknown";
    }

    private String parseOs(@Nullable String ua) {
        if (ua == null) return "Unknown";
        if (ua.contains("Windows")) return "Windows";
        if (ua.contains("Macintosh") || ua.contains("Mac OS X")) return "macOS";
        if (ua.contains("Linux")) return "Linux";
        if (ua.contains("Android")) return "Android";
        if (ua.contains("iPhone") || ua.contains("iPad")) return "iOS";
        return "Unknown";
    }
}
