package com.eagle.system.base.application.service;

import com.eagle.system.base.domain.model.enums.RoleStatus;
import com.eagle.system.log.application.query.LogQueries;
import com.eagle.system.base.domain.repository.RoleRepository;
import com.eagle.system.base.domain.repository.UserRepository;
import com.eagle.system.base.infrastructure.config.AdminProperties;
import com.eagle.system.base.infrastructure.remote.AuthClientFacade;
import com.eagle.system.base.interfaces.dto.response.DashboardStatsResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DashboardApplicationServiceTest {

    @Mock
    UserRepository userRepository;
    @Mock
    RoleRepository roleRepository;
    @Mock
    LogQueries logQueries;
    @Mock
    MonitorApplicationService monitorApplicationService;
    @Mock
    AuthClientFacade authClientFacade;
    @Mock
    AdminProperties adminProperties;
    @InjectMocks
    DashboardApplicationService service;

    private static <T> T eq(T value) {
        return org.mockito.ArgumentMatchers.eq(value);
    }

    @Nested
    @DisplayName("getStats")
    class GetStats {
        @Test
        @DisplayName("应Aggregate")
        void shouldAggregate() {
            when(adminProperties.getUsername()).thenReturn("admin");
            // userCount 取 auth 权威源(>=0 不走 fallback)
            when(authClientFacade.countAccounts()).thenReturn(50L);
            when(userRepository.countByCreateTimeSinceAndUsernameNot(any(), eq("admin"))).thenReturn(5L);
            when(roleRepository.count()).thenReturn(8L);
            when(roleRepository.countByStatus(RoleStatus.NORMAL)).thenReturn(6L);
            // today=20 vs yesterday=10 → +100.0%
            when(logQueries.countsForDay(any())).thenReturn(new LogQueries.DailyCounts(20, 10, 200, 1));
            when(monitorApplicationService.countOnlineUsers()).thenReturn(3L);

            DashboardStatsResponse stats = service.getStats();

            assertEquals(50L, stats.userCount());
            assertEquals(5L, stats.userCountLast7Days());
            assertEquals(8L, stats.roleCount());
            assertEquals(20L, stats.todayLoginCount());
            assertEquals(100.0, stats.todayLoginVsYesterday());
            assertEquals(200L, stats.todayLogCount());
            assertEquals(1L, stats.todayExceptionCount());
            assertEquals(3L, stats.onlineUserCount());
        }

        @Test
        @DisplayName("auth facade 降级返回 -1 时,userCount 回退 base_user 兜底")
        void shouldFallbackToLocalCountWhenAuthDown() {
            when(adminProperties.getUsername()).thenReturn("admin");
            when(authClientFacade.countAccounts()).thenReturn(-1L);
            when(userRepository.countByUsernameNot("admin")).thenReturn(42L);
            when(userRepository.countByCreateTimeSinceAndUsernameNot(any(), eq("admin"))).thenReturn(0L);
            when(roleRepository.count()).thenReturn(0L);
            when(roleRepository.countByStatus(any())).thenReturn(0L);
            when(logQueries.countsForDay(any())).thenReturn(new LogQueries.DailyCounts(0, 0, 0, 0));
            when(monitorApplicationService.countOnlineUsers()).thenReturn(0L);

            DashboardStatsResponse stats = service.getStats();
            assertEquals(42L, stats.userCount());
        }

        @Test
        @DisplayName("应Handle零Yesterday")
        void shouldHandleZeroYesterday() {
            when(adminProperties.getUsername()).thenReturn("admin");
            when(authClientFacade.countAccounts()).thenReturn(0L);
            when(userRepository.countByCreateTimeSinceAndUsernameNot(any(), eq("admin"))).thenReturn(0L);
            when(roleRepository.count()).thenReturn(0L);
            when(roleRepository.countByStatus(any())).thenReturn(0L);
            when(logQueries.countsForDay(any())).thenReturn(new LogQueries.DailyCounts(5, 0, 0, 0));
            when(monitorApplicationService.countOnlineUsers()).thenReturn(0L);

            DashboardStatsResponse stats = service.getStats();
            assertEquals(100.0, stats.todayLoginVsYesterday());
            assertEquals(0L, stats.onlineUserCount());
        }
    }
}
