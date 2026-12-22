package com.eagle.system.operations.application.service;

import com.eagle.common.exception.DomainException;
import com.eagle.common.exception.codes.OperationErrorCode;
import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.common.tenant.TenantProperties;
import com.eagle.common.tenant.TenantRuntime;
import com.eagle.system.operations.application.dto.OnlineUserListView;
import com.eagle.system.operations.domain.port.OnlineSessionPort;
import com.eagle.system.operations.domain.port.OnlineUserSnapshot;
import com.eagle.system.operations.domain.port.ServiceDiscoveryProbePort;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("多租户在线用户监控与强退隔离")
class MonitorTenantScopingTest {

    @Mock
    private OnlineSessionPort onlineSessions;
    @Mock
    private ServiceDiscoveryProbePort serviceDiscoveryProbe;
    @InjectMocks
    private MonitorApplicationService service;

    @BeforeEach
    void setUp() {
        TenantProperties props = new TenantProperties();
        props.setEnabled(true);
        TenantRuntime.configureForTest(props);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        TenantContextHolder.clear();
        TenantRuntime.reset();
    }

    @Test
    @DisplayName("普通租户管理员仅可查看并统计当前租户在线会话")
    void shouldFilterOnlineUsersByCurrentTenantForNonSuperAdmin() {
        setAuth("admin-a", "jti-self", "ROLE_admin");
        TenantContextHolder.setTenantId("t-alpha");

        LocalDateTime now = LocalDateTime.of(2026, 12, 9, 10, 0);
        when(onlineSessions.page("t-alpha", 0, 50)).thenReturn(new OnlineSessionPort.Page(1, List.of(
                snapshot("tok-a1", 101L, "alice", now, "t-alpha"))));
        when(onlineSessions.count("t-alpha")).thenReturn(1L);

        OnlineUserListView list = service.listOnlineUsers(0, 50);
        long count = service.countOnlineUsers();

        assertThat(list.totalCount()).isEqualTo(1);
        assertThat(list.users()).extracting("tokenId").containsExactly("tok-a1");
        assertThat(count).isEqualTo(1);
    }

    @Test
    @DisplayName("非超级管理员未绑定租户上下文时在线用户视图与计数 fail-closed 返回空")
    void shouldReturnEmptyWhenUnboundNonSuperAdmin() {
        setAuth("admin-a", "jti-self", "ROLE_admin");
        OnlineUserListView list = service.listOnlineUsers(0, 50);
        long count = service.countOnlineUsers();

        assertThat(list.totalCount()).isZero();
        assertThat(list.users()).isEmpty();
        assertThat(count).isZero();
    }

    @Test
    @DisplayName("普通租户管理员强退其他租户或未知归属会话时被拒绝")
    void shouldRejectCrossTenantForceLogoutForNonSuperAdmin() {
        setAuth("admin-a", "jti-self", "ROLE_admin");
        TenantContextHolder.setTenantId("t-alpha");

        when(onlineSessions.belongsTo("t-alpha", "tok-b1")).thenReturn(false);
        when(onlineSessions.belongsTo("t-alpha", "tok-unknown")).thenReturn(false);
        when(onlineSessions.belongsTo("t-alpha", "tok-a1")).thenReturn(true);

        assertThatThrownBy(() -> service.forceLogout("tok-b1"))
                .isInstanceOf(DomainException.class)
                .hasFieldOrPropertyWithValue("errorCode", OperationErrorCode.OPERATION_NOT_ALLOWED);
        verify(onlineSessions, never()).forceLogout("tok-b1");

        assertThatThrownBy(() -> service.forceLogout("tok-unknown"))
                .isInstanceOf(DomainException.class)
                .hasFieldOrPropertyWithValue("errorCode", OperationErrorCode.OPERATION_NOT_ALLOWED);
        verify(onlineSessions, never()).forceLogout("tok-unknown");

        service.forceLogout("tok-a1");
        verify(onlineSessions).forceLogout("tok-a1");
    }

    @Test
    @DisplayName("平台超级管理员可跨租户查看在线用户并强退任意租户会话")
    void shouldAllowPlatformSuperAdminAcrossTenants() {
        setAuth("root", "jti-root", "ROLE_super_admin");
        TenantContextHolder.setTenantId("0");

        LocalDateTime now = LocalDateTime.of(2026, 12, 9, 10, 0);
        when(onlineSessions.page(null, 0, 50)).thenReturn(new OnlineSessionPort.Page(2, List.of(
                snapshot("tok-a1", 101L, "alice", now, "t-alpha"),
                snapshot("tok-b1", 201L, "bob", now, "t-beta"))));

        OnlineUserListView list = service.listOnlineUsers(0, 50);
        assertThat(list.totalCount()).isEqualTo(2);

        service.forceLogout("tok-b1");
        verify(onlineSessions).forceLogout("tok-b1");
    }

    @Test
    @DisplayName("平台全局列表不影响租户看板，切换和撤权后按当前租户去重计数")
    void shouldCountOnlySelectedTenantWhenPlatformAdminChangesScope() {
        LocalDateTime now = LocalDateTime.of(2026, 12, 9, 10, 0);
        var alice = snapshot("a", 101L, "alice", now, "t-alpha");
        when(onlineSessions.page(null, 0, 50)).thenReturn(new OnlineSessionPort.Page(4, List.of(
                alice, snapshot("a2", 101L, "alice", now, "t-alpha"),
                snapshot("b", 201L, "bob", now, "t-beta"),
                snapshot("c", 202L, "charlie", now, "t-beta"),
                snapshot("old", 301L, "legacy", now, null))));
        when(onlineSessions.page("t-alpha", 0, 50)).thenReturn(new OnlineSessionPort.Page(1, List.of(alice)));
        when(onlineSessions.count("t-alpha")).thenReturn(1L);
        when(onlineSessions.count("t-beta")).thenReturn(2L);
        when(onlineSessions.count(null)).thenReturn(4L);
        setAuth("root", "root", "ROLE_super_admin");
        TenantContextHolder.setTenantId("t-alpha");
        assertThat(service.listOnlineUsers(0, 50).totalCount()).isEqualTo(4);
        assertThat(service.countOnlineUsers()).isEqualTo(1);
        TenantContextHolder.setTenantId("t-beta");
        assertThat(service.countOnlineUsers()).isEqualTo(2);
        TenantContextHolder.clear();
        assertThat(service.countOnlineUsers()).isZero();
        TenantContextHolder.setTenantId("t-alpha");
        setAuth("root", "new", "ROLE_admin");
        assertThat(service.listOnlineUsers(0, 50).totalCount()).isEqualTo(1);
        assertThat(service.countOnlineUsers()).isEqualTo(1);
        TenantRuntime.reset();
        assertThat(service.countOnlineUsers()).isEqualTo(4);
    }

    @Test
    @DisplayName("远端返回异租户或半页数据时拒绝整个结果，未绑定租户不能强退")
    void shouldRejectWhenDownstreamPageIsInconsistent() {
        setAuth("admin-a", "self", "ROLE_admin");
        assertThatThrownBy(() -> service.forceLogout("unknown")).isInstanceOf(DomainException.class);
        TenantContextHolder.setTenantId("t-alpha");
        when(onlineSessions.page("t-alpha", 0, 10))
                .thenReturn(new OnlineSessionPort.Page(1, List.of(
                        snapshot("foreign", 3L, "other", LocalDateTime.now(), "t-beta"))))
                .thenReturn(new OnlineSessionPort.Page(2, List.of(
                        snapshot("local", 2L, "local", LocalDateTime.now(), "t-alpha"))));
        for (int i = 0; i < 2; i++) {
            assertThatThrownBy(() -> service.listOnlineUsers(0, 10))
                    .isInstanceOf(com.eagle.common.exception.ServiceException.class);
        }
        when(onlineSessions.count("t-alpha")).thenThrow(
                com.eagle.common.exception.codes.CommonErrorCode.SERVICE_UNAVAILABLE.toServiceException());
        assertThatThrownBy(service::countOnlineUsers).isInstanceOf(com.eagle.common.exception.ServiceException.class);
    }

    private void setAuth(String username, String jti, String authority) {
        Jwt jwt = Jwt.withTokenValue("token")
                .header("alg", "none")
                .claim("jti", jti)
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(60))
                .build();
        TestingAuthenticationToken auth = new TestingAuthenticationToken(username, jwt, authority);
        auth.setAuthenticated(true);
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    private OnlineUserSnapshot snapshot(String tokenId, Long userId, String username,
                                        LocalDateTime loginTime, String tenantId) {
        return new OnlineUserSnapshot(
                tokenId, userId, username, "127.0.0.1",
                loginTime, loginTime, "Chrome", "macOS", 3600L, tenantId);
    }
}
