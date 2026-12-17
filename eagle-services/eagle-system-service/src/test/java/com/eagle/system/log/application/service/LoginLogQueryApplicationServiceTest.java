package com.eagle.system.log.application.service;

import com.eagle.system.log.application.command.LogSearchQuery;
import com.eagle.system.log.application.command.LoginLogSearchQuery;
import com.eagle.system.log.application.dto.LoginLogItemView;
import com.eagle.system.log.domain.model.SysLog;
import com.eagle.system.log.domain.model.enums.LogStatus;
import com.eagle.system.log.domain.model.enums.LogType;
import com.eagle.system.log.domain.repository.LogRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class LoginLogQueryApplicationServiceTest {

    @Mock
    LogApplicationService logApplicationService;
    @Mock
    LogRepository logRepository;
    @InjectMocks
    LoginLogQueryApplicationService service;

    @Test
    @DisplayName("无显式排序时应按创建时间和ID倒序查询")
    void shouldApplyDefaultSortWhenQueryLoginLogsWithoutSort() {
        when(logRepository.countByLogTypeAndPeriod(any(), any(), any())).thenReturn(0L);
        when(logRepository.countByLogTypeAndStatusAndPeriod(any(), any(), any(), any())).thenReturn(0L);
        when(logRepository.countDistinctUsernameByLogTypeAndPeriod(any(), any(), any())).thenReturn(0L);
        when(logApplicationService.queryLogs(any(LogSearchQuery.class), any(Pageable.class))).thenReturn(Page.empty());

        service.queryLoginLogs(new LoginLogSearchQuery(null, null, null, null, null), PageRequest.of(0, 20));

        ArgumentCaptor<Pageable> pageableCaptor = ArgumentCaptor.forClass(Pageable.class);
        verify(logApplicationService).queryLogs(any(LogSearchQuery.class), pageableCaptor.capture());

        Sort sort = pageableCaptor.getValue().getSort();
        assertEquals(Sort.Direction.DESC, sort.getOrderFor("createTime").getDirection());
        assertEquals(Sort.Direction.DESC, sort.getOrderFor("id").getDirection());
    }

    @Test
    @DisplayName("按失败状态筛选时保留请求排序，返回当日总体统计和分页明细")
    void shouldKeepDailyCountsAndClientSortWhenFilteringFailures() {
        var start = LocalDateTime.of(2026, 12, 1, 0, 0);
        var end = start.plusDays(1);
        var request = new LoginLogSearchQuery("alice", "10.0", "FAIL", start, end);
        var pageable = PageRequest.of(1, 1, Sort.by("username"));
        var query = new LogSearchQuery("LOGIN", "FAILURE", "alice", null, "10.0", start, end);
        SysLog row = SysLog.createLoginLog("登录失败", null, 10L, "alice", "10.0.0.1", "Windows Chrome",
                "原因", null, LogStatus.FAILURE);
        ReflectionTestUtils.setField(row, "id", 9L);
        ReflectionTestUtils.setField(row, "createTime", start);

        when(logApplicationService.queryLogs(query, pageable)).thenReturn(new PageImpl<>(List.of(row), pageable, 3));
        when(logRepository.countByLogTypeAndPeriod(eq(LogType.LOGIN), any(), any())).thenReturn(12L);
        when(logRepository.countByLogTypeAndStatusAndPeriod(eq(LogType.LOGIN), eq(LogStatus.FAILURE), any(), any()))
                .thenReturn(4L);
        when(logRepository.countDistinctUsernameByLogTypeAndPeriod(eq(LogType.LOGIN), any(), any())).thenReturn(7L);

        var result = service.queryLoginLogs(request, pageable);

        assertEquals(12L, result.todayTotal());
        assertEquals(4L, result.todayFail());
        assertEquals(7L, result.todayUniqueUsers());
        assertEquals(pageable, result.page().getPageable());
        assertEquals(3L, result.page().getTotalElements());
        assertEquals(List.of(new LoginLogItemView(9L, 10L, "alice", "10.0.0.1",
                "Chrome", "Windows", "FAIL", start.toString(), "原因")), result.page().getContent());
    }

    @ParameterizedTest
    @CsvSource({
            ", Unknown, Unknown",
            "other, Unknown, Unknown",
            "Macintosh Chrome Edg, Edge, macOS",
            "Mac OS X Safari, Safari, macOS",
            "Linux Firefox, Firefox, Linux",
            "Android Chrome, Chrome, Android",
            "iPhone Safari, Safari, iOS",
            "iPad Safari, Safari, iOS"
    })
    @DisplayName("登录成功明细对缺失时间和未知客户端提供稳定展示，只返回解析后的浏览器和系统")
    void shouldMapClientFieldsWhenProjectingLoginHistory(String agent, String browser, String os) {
        var row = SysLog.createLoginLog("登录成功", null, 10L, "alice", "192.0.2.1",
                agent, null, null, LogStatus.SUCCESS);
        ReflectionTestUtils.setField(row, "id", 9L);
        when(logApplicationService.queryLogs(any(LogSearchQuery.class), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(row)));

        var result = service.queryLoginLogs(new LoginLogSearchQuery(null, null, null, null, null),
                PageRequest.of(0, 10));
        assertEquals(List.of(new LoginLogItemView(9L, 10L, "alice", "192.0.2.1",
                browser, os, "SUCCESS", null, null)), result.page().getContent());
    }
}
