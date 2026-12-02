package com.eagle.system.base.application.service;

import com.eagle.system.base.domain.model.enums.RoleStatus;
import com.eagle.system.log.application.query.LogQueries;
import com.eagle.system.base.domain.repository.RoleRepository;
import com.eagle.system.base.domain.repository.UserRepository;
import com.eagle.system.base.infrastructure.config.AdminProperties;
import com.eagle.system.base.infrastructure.remote.AuthClientFacade;
import com.eagle.system.base.interfaces.dto.response.DashboardStatsResponse;
import com.eagle.system.log.application.query.LogSummaryItem;
import com.eagle.system.log.application.query.LoginTrendItem;
import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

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

    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final LogQueries logQueries;
    private final MonitorApplicationService monitorApplicationService;
    private final AuthClientFacade authClientFacade;
    private final AdminProperties adminProperties;

    /**
     * 获取仪表盘统计卡片数据
     *
     * @return 统计数据
     */
    @Cacheable(value = "DASHBOARD_STATS")
    @Transactional(readOnly = true)
    public DashboardStatsResponse getStats() {
        LocalDate today = LocalDate.now();
        LocalDateTime sevenDaysAgo = today.minusDays(7).atStartOfDay();

        var logCounts = logQueries.countsForDay(today);
        long todayLogins = logCounts.logins();
        long yesterdayLogins = logCounts.previousDayLogins();
        // 昨日为0时，视为增长100%；否则计算百分比变化，保留一位小数
        double vsYesterday = yesterdayLogins == 0 ? 100.0
                : Math.round((todayLogins - yesterdayLogins) * 1000.0 / yesterdayLogins) / 10.0;

        // userCount 取权威源 auth_account：base_user 镜像依赖 RocketMQ 同步链路，broker 抖动期会偏小。
        // facade 熔断降级返回 -1 时回退到 base_user 兜底（至少有数字可显示）。
        String adminUsername = adminProperties.getUsername();
        long authAccountCount = authClientFacade.countAccounts();
        long userCount = authAccountCount >= 0 ? authAccountCount : userRepository.countByUsernameNot(adminUsername);

        return new DashboardStatsResponse(
                userCount,
                userRepository.countByCreateTimeSinceAndUsernameNot(sevenDaysAgo, adminUsername),
                roleRepository.count(),
                roleRepository.countByStatus(RoleStatus.NORMAL),
                todayLogins,
                vsYesterday,
                logCounts.total(),
                logCounts.exceptions(),
                monitorApplicationService.countOnlineUsers());
    }

    public List<LoginTrendItem> getLoginTrend(int days) {
        return logQueries.getLoginTrend(days);
    }

    public List<LogSummaryItem> getLogSummary() {
        return logQueries.getLogSummary();
    }
}
