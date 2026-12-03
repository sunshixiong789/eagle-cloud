package com.eagle.system.log.application.service;

import com.eagle.system.log.domain.model.enums.LogStatus;
import com.eagle.system.log.domain.model.enums.LogType;
import com.eagle.system.log.domain.repository.LogRepository;
import com.eagle.system.log.interfaces.dto.request.LogQueryRequest;
import com.eagle.system.log.interfaces.dto.request.LoginLogQueryRequest;
import com.eagle.system.log.interfaces.dto.response.LogResponse;
import com.eagle.system.log.interfaces.dto.response.LoginLogItemResponse;
import com.eagle.system.log.interfaces.dto.response.LoginLogStatsResponse;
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
    public LoginLogStatsResponse queryLoginLogs(LoginLogQueryRequest request, Pageable pageable) {
        LocalDateTime todayStart = LocalDate.now().atStartOfDay();
        LocalDateTime tomorrowStart = todayStart.plusDays(1);

        LogQueryRequest logRequest = new LogQueryRequest(
                LogType.LOGIN.name(),
                "FAIL".equals(request.status()) ? "FAILURE" : request.status(),
                request.username(),
                null,
                request.ip(),
                request.startTime(),
                request.endTime());

        long todayTotal = logRepository.countByLogTypeAndPeriod(LogType.LOGIN, todayStart, tomorrowStart);
        long todayFail = logRepository.countByLogTypeAndStatusAndPeriod(
                LogType.LOGIN, LogStatus.FAILURE, todayStart, tomorrowStart);
        long todayUniqueUsers = logRepository.countDistinctUsernameByLogTypeAndPeriod(
                LogType.LOGIN, todayStart, tomorrowStart);

        return new LoginLogStatsResponse(
                todayTotal,
                todayFail,
                todayUniqueUsers,
                logApplicationService.queryLogs(logRequest, withDefaultLoginLogSort(pageable))
                        .map(this::toLoginLogItem));
    }

    private static Pageable withDefaultLoginLogSort(Pageable pageable) {
        if (pageable.getSort().isSorted()) {
            return pageable;
        }
        return PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(), DEFAULT_LOGIN_LOG_SORT);
    }

    private LoginLogItemResponse toLoginLogItem(LogResponse log) {
        return new LoginLogItemResponse(
                log.id(),
                log.userId(),
                log.username(),
                log.remoteAddr(),
                parseBrowser(log.userAgent()),
                parseOs(log.userAgent()),
                "FAILURE".equals(log.status()) ? "FAIL" : log.status(),
                log.createTime() != null ? log.createTime().toString() : null,
                log.exception());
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
