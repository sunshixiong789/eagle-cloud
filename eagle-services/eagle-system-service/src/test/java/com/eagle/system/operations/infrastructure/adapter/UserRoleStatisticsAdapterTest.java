package com.eagle.system.operations.infrastructure.adapter;

import com.eagle.system.operations.domain.port.UserRoleStatisticsPort;
import com.eagle.system.userrole.application.query.UserRoleStatisticsQuery;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("UserRoleStatisticsAdapter")
class UserRoleStatisticsAdapterTest {

    @Mock
    private UserRoleStatisticsQuery query;

    @InjectMocks
    private UserRoleStatisticsAdapter adapter;

    @Test
    @DisplayName("应将 UserRoleStatisticsQuery 结果翻译为 operations 端口快照")
    void shouldTranslateQueryCounts() {
        LocalDateTime since = LocalDateTime.of(2026, 12, 1, 0, 0);
        when(query.countSince(since)).thenReturn(new UserRoleStatisticsQuery.Counts(100, 12, 5, 4));

        assertThat(adapter.countSince(since)).isEqualTo(new UserRoleStatisticsPort.Counts(100, 12, 5, 4));
    }
}
