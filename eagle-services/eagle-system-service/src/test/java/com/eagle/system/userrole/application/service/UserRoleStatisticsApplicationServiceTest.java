package com.eagle.system.userrole.application.service;

import com.eagle.system.userrole.application.query.UserRoleStatisticsQuery;
import com.eagle.system.userrole.config.AdminProperties;
import com.eagle.system.userrole.domain.model.enums.RoleStatus;
import com.eagle.system.userrole.domain.port.AccountQueryPort;
import com.eagle.system.userrole.domain.repository.RoleRepository;
import com.eagle.system.userrole.domain.repository.UserRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UserRoleStatisticsApplicationServiceTest {

    private static final LocalDateTime SINCE = LocalDate.of(2026, 12, 1).atStartOfDay();

    @Mock UserRepository users;
    @Mock RoleRepository roles;
    @Mock AdminProperties admin;
    @Mock AccountQueryPort auth;
    @InjectMocks UserRoleStatisticsApplicationService statistics;

    @Test
    @DisplayName("Auth 返回零个账号时仍采用权威计数，新增用户排除配置的管理员")
    void shouldUseAuthoritativeZeroWhenAuthAvailable() {
        when(admin.getUsername()).thenReturn("root");
        when(auth.countAccounts()).thenReturn(0L);
        when(users.countByCreateTimeSinceAndUsernameNot(SINCE, "root")).thenReturn(5L);
        when(roles.count()).thenReturn(8L);
        when(roles.countByStatus(RoleStatus.NORMAL)).thenReturn(6L);

        assertThat(statistics.countSince(SINCE)).isEqualTo(new UserRoleStatisticsQuery.Counts(0, 5, 8, 6));
        verify(users, never()).countByUsernameNot("root");
    }

    @Test
    @DisplayName("Auth 账号数降级时回退本地计数并排除管理员")
    void shouldUseLocalUserCountWhenAuthUnavailable() {
        when(admin.getUsername()).thenReturn("root");
        when(auth.countAccounts()).thenReturn(-1L);
        when(users.countByUsernameNot("root")).thenReturn(42L);

        assertThat(statistics.countSince(SINCE).users()).isEqualTo(42);
    }

    @Test
    @DisplayName("统计查询不应包裹数据库事务，避免跨服务计数占用连接池")
    void shouldNotDeclareTransactional() throws NoSuchMethodException {
        var method = UserRoleStatisticsApplicationService.class.getMethod("countSince", LocalDateTime.class);
        assertThat(method.isAnnotationPresent(Transactional.class)).isFalse();
    }
}
