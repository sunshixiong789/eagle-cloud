package com.eagle.system.log.interfaces.controller;

import com.eagle.system.log.application.command.LoginLogSearchQuery;
import com.eagle.system.log.application.dto.LoginLogStatsView;
import com.eagle.system.log.application.service.LoginLogQueryApplicationService;
import com.eagle.system.log.interfaces.dto.request.LoginLogQueryRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.web.PageableHandlerMethodArgumentResolver;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringJUnitConfig(LoginLogControllerTest.Config.class)
class LoginLogControllerTest {

    @TestConfiguration(proxyBeanMethods = false)
    @EnableMethodSecurity
    @Import(LoginLogController.class)
    static class Config {}

    @Autowired
    LoginLogController controller;
    @MockitoBean
    LoginLogQueryApplicationService queries;

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("管理员仍可从监控 URL 按用户名和页码查询登录日志")
    void shouldServeExistingMonitorRouteForAdmin() throws Exception {
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken("admin", null, "ROLE_admin"));
        var page = PageRequest.of(0, 5);
        var request = new LoginLogSearchQuery("alice", null, null, null, null);
        when(queries.queryLoginLogs(request, page))
                .thenReturn(new LoginLogStatsView(12, 2, 8, new PageImpl<>(List.of(), page, 0)));

        MockMvcBuilders.standaloneSetup(controller)
                .setCustomArgumentResolvers(new PageableHandlerMethodArgumentResolver())
                .build()
                .perform(get("/monitor/login-logs").param("username", "alice").param("page", "0").param("size", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.todayTotal").value(12))
                .andExpect(jsonPath("$.todayFail").value(2))
                .andExpect(jsonPath("$.todayUniqueUsers").value(8))
                .andExpect(jsonPath("$.page.content").isArray());
    }

    @Test
    @DisplayName("普通用户不能读取登录日志")
    void shouldDenyNonAdminBeforeRunningQuery() {
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken("alice", null, "ROLE_user"));

        assertThatThrownBy(() -> controller.queryLoginLogs(
                new LoginLogQueryRequest(null, null, null, null, null), PageRequest.of(0, 5)))
                .isInstanceOf(AccessDeniedException.class);
        verifyNoInteractions(queries);
    }
}
