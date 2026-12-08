package com.eagle.system.userrole.infrastructure.adapter;

import com.eagle.system.log.application.query.LogQueries;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("LoginHistoryAdapter")
class LoginHistoryAdapterTest {

    @Mock
    private LogQueries logQueries;

    @InjectMocks
    private LoginHistoryAdapter adapter;

    @Test
    @DisplayName("应委托 LogQueries 批量返回最近成功登录时间")
    void shouldDelegateLatestSuccessfulLogins() {
        LocalDateTime now = LocalDateTime.of(2026, 12, 8, 9, 0);
        when(logQueries.latestSuccessfulLogins(Set.of("alice"))).thenReturn(Map.of("alice", now));

        assertThat(adapter.latestSuccessfulLogins(Set.of("alice"))).containsEntry("alice", now);
    }
}
