package com.eagle.system.operations.interfaces.controller;

import com.eagle.resource.server.config.EagleAuthorizationExpressions;
import com.eagle.system.operations.application.dto.DashboardStatsView;
import com.eagle.system.operations.application.dto.OnlineUserListView;
import com.eagle.system.operations.application.dto.OnlineUserView;
import com.eagle.system.operations.application.service.DashboardApplicationService;
import com.eagle.system.operations.application.service.MonitorApplicationService;
import com.eagle.system.operations.domain.port.LogStatisticsPort;
import com.eagle.system.operations.domain.port.ServiceDiscoveryProbePort;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringJUnitConfig(OperationsControllerTest.Config.class)
class OperationsControllerTest {

    @TestConfiguration(proxyBeanMethods = false)
    @EnableMethodSecurity
    @Import({DashboardController.class, MonitorController.class})
    static class Config {

        @Bean("eagleAuthz")
        EagleAuthorizationExpressions eagleAuthz() {
            return new EagleAuthorizationExpressions();
        }
    }

    @Autowired DashboardController dashboard;
    @Autowired MonitorController monitor;
    @MockitoBean DashboardApplicationService dashboardService;
    @MockitoBean MonitorApplicationService monitorService;
    MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(dashboard, monitor).build();
    }

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("普通用户通过原有看板接口读取统计、默认三十天趋势和日志分布")
    void shouldServeDashboardRoutesToUser() throws Exception {
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken("alice", null, "ROLE_user"));
        when(dashboardService.getStats()).thenReturn(new DashboardStatsView(12, 3, 4, 2, 10, 100, 11, 1, 5));
        when(dashboardService.getLoginTrend(30)).thenReturn(List.of(new LogStatisticsPort.LoginTrendPoint("2026-12-02", 10)));
        when(dashboardService.getLogSummary()).thenReturn(List.of(new LogStatisticsPort.LogTypeCount("LOGIN", 10)));

        mvc.perform(get("/dashboard/stats")).andExpect(status().isOk())
                .andExpect(jsonPath("$.userCount").value(12)).andExpect(jsonPath("$.onlineUserCount").value(5));
        mvc.perform(get("/dashboard/login-trend")).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].date").value("2026-12-02")).andExpect(jsonPath("$[0].count").value(10));
        mvc.perform(get("/dashboard/log-summary")).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].logType").value("LOGIN"));
    }

    @Test
    @DisplayName("管理员通过原有监控接口查看服务与会话并按令牌下线")
    void shouldServeMonitorRoutesToAdmin() throws Exception {
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken("admin", null, "ROLE_admin"));
        var user = new OnlineUserView("jti", 7L, "alice", "127.0.0.1", null, null, null, null);
        when(monitorService.listOnlineUsers(0, 50)).thenReturn(new OnlineUserListView(1, List.of(user)));
        when(monitorService.listServices()).thenReturn(List.of(
                new ServiceDiscoveryProbePort.ServiceStatusSnapshot(
                        "auth", "auth", "DOWN", null, 0, List.of(), null, null, null)));

        mvc.perform(get("/monitor/online-users")).andExpect(status().isOk())
                .andExpect(jsonPath("$.totalCount").value(1)).andExpect(jsonPath("$.users[0].tokenId").value("jti"));
        mvc.perform(get("/monitor/services")).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].serviceId").value("auth")).andExpect(jsonPath("$[0].status").value("DOWN"));
        mvc.perform(delete("/monitor/online-users/jti")).andExpect(status().isNoContent())
                .andExpect(content().string(""));
        verify(monitorService).forceLogout("jti");
    }

    @Test
    @DisplayName("普通用户不能访问三个运维监控操作")
    void shouldDenyMonitorOperationsToNonAdmin() {
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken("alice", null, "ROLE_user"));

        assertThatThrownBy(() -> monitor.listOnlineUsers(0, 50)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(monitor::listServices).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> monitor.forceLogout("jti")).isInstanceOf(AccessDeniedException.class);
        verifyNoInteractions(monitorService);
    }
}
