package com.eagle.system.operations.application.service;

import com.eagle.common.exception.AppException;
import com.eagle.common.exception.DomainException;
import com.eagle.common.exception.codes.OperationErrorCode;
import com.eagle.system.operations.application.dto.OnlineUserListView;
import com.eagle.system.operations.domain.port.OnlineSessionPort;
import com.eagle.system.operations.domain.port.OnlineUserSnapshot;
import com.eagle.system.operations.domain.port.ServiceDiscoveryProbePort;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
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
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MonitorApplicationServiceTest {

    @Mock
    OnlineSessionPort onlineSessions;
    @Mock
    ServiceDiscoveryProbePort serviceDiscoveryProbe;
    @InjectMocks
    MonitorApplicationService service;

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("应将服务探测快照映射为 ServiceStatusResponse")
    void shouldMapServiceStatusSnapshots() {
        when(serviceDiscoveryProbe.listServices()).thenReturn(List.of(
                new ServiceDiscoveryProbePort.ServiceStatusSnapshot(
                        "auth",
                        "认证服务",
                        "UP",
                        "UP",
                        1,
                        List.of(new ServiceDiscoveryProbePort.ServiceInstanceSnapshot(
                                "auth-1", "127.0.0.1", 8081, Map.of("spring-doc-name", "认证服务"))),
                        0.25,
                        1024L,
                        2048L)));

        var statuses = service.listServices();

        assertEquals(1, statuses.size());
        var status = statuses.getFirst();
        assertEquals("auth", status.serviceId());
        assertEquals("认证服务", status.displayName());
        assertEquals("UP", status.status());
        assertEquals("UP", status.healthStatus());
        assertEquals(1, status.healthyCount());
        assertEquals(0.25, status.cpuUsage());
        assertEquals(1024L, status.memUsed());
        assertEquals(2048L, status.memMax());
        assertEquals("auth-1", status.instances().getFirst().instanceId());
    }

    @Nested
    @DisplayName("listOnlineUsers")
    class ListOnline {
        @Test
        @DisplayName("应映射")
        void shouldMap() {
            OnlineUserSnapshot info = new OnlineUserSnapshot(
                    "jti-1", 100L, "alice", "127.0.0.1",
                    LocalDateTime.now(), LocalDateTime.now(),
                    "Chrome", "macOS", 3600L);
            when(onlineSessions.page(null, 0, 50)).thenReturn(new OnlineSessionPort.Page(1, List.of(info)));

            OnlineUserListView resp = service.listOnlineUsers(0, 50);

            assertEquals(1, resp.totalCount());
            assertEquals("jti-1", resp.users().get(0).tokenId());
        }

        @Test
        @DisplayName("应Deduplicate通过用户ID")
        void shouldDeduplicateByUserId() {
            LocalDateTime older = LocalDateTime.now().minusHours(1);
            LocalDateTime newer = LocalDateTime.now();
            OnlineUserSnapshot oldSession = new OnlineUserSnapshot(
                    "jti-old", 100L, "alice", "10.0.0.1",
                    older, older, "Chrome", "macOS", 3600L);
            OnlineUserSnapshot newSession = new OnlineUserSnapshot(
                    "jti-new", 100L, "alice", "10.0.0.2",
                    newer, newer, "Firefox", "Windows", 3600L);
            when(onlineSessions.page(null, 0, 50)).thenReturn(new OnlineSessionPort.Page(1, List.of(oldSession, newSession)));

            OnlineUserListView resp = service.listOnlineUsers(0, 50);

            assertEquals(1, resp.totalCount());
            assertEquals("jti-new", resp.users().get(0).tokenId());
            assertEquals("10.0.0.2", resp.users().get(0).ip());
        }

        @Test
        @DisplayName("应Keep不同Users")
        void shouldKeepDifferentUsers() {
            OnlineUserSnapshot a = new OnlineUserSnapshot(
                    "jti-a", 100L, "alice", "10.0.0.1",
                    LocalDateTime.now(), LocalDateTime.now(),
                    "Chrome", "macOS", 3600L);
            OnlineUserSnapshot b = new OnlineUserSnapshot(
                    "jti-b", 200L, "bob", "10.0.0.2",
                    LocalDateTime.now(), LocalDateTime.now(),
                    "Chrome", "Linux", 3600L);
            when(onlineSessions.page(null, 0, 50)).thenReturn(new OnlineSessionPort.Page(2, List.of(a, b)));

            OnlineUserListView resp = service.listOnlineUsers(0, 50);

            assertEquals(2, resp.totalCount());
        }

        @Test
        @DisplayName("无用户ID时应Deduplicate通过用户名")
        void shouldDeduplicateByUsernameWhenNoUserId() {
            LocalDateTime older = LocalDateTime.now().minusHours(1);
            LocalDateTime newer = LocalDateTime.now();
            OnlineUserSnapshot oldSession = new OnlineUserSnapshot(
                    "jti-old", null, "anon", "10.0.0.1",
                    older, older, "Chrome", "macOS", 3600L);
            OnlineUserSnapshot newSession = new OnlineUserSnapshot(
                    "jti-new", null, "anon", "10.0.0.2",
                    newer, newer, "Firefox", "Windows", 3600L);
            when(onlineSessions.page(null, 0, 50)).thenReturn(new OnlineSessionPort.Page(1, List.of(oldSession, newSession)));

            OnlineUserListView resp = service.listOnlineUsers(0, 50);

            assertEquals(1, resp.totalCount());
            assertEquals("jti-new", resp.users().get(0).tokenId());
        }
    }

    @Nested
    @DisplayName("forceLogout")
    class ForceLogout {

        @Test
        @DisplayName("应拒绝SelfKick")
        void shouldRejectSelfKick() {
            Jwt jwt = Jwt.withTokenValue("token").header("alg", "none")
                    .claim("jti", "self-jti")
                    .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60))
                    .build();
            // 用 Jwt 自身作为 credentials；服务从 auth.getCredentials() 抽 JTI
            TestingAuthenticationToken auth =
                    new TestingAuthenticationToken("alice", jwt);
            auth.setAuthenticated(true);
            SecurityContextHolder.getContext().setAuthentication(auth);

            AppException ex = assertThrows(DomainException.class,
                    () -> service.forceLogout("self-jti"));
            assertEquals(OperationErrorCode.OPERATION_NOT_ALLOWED, ex.getErrorCode());
            verify(onlineSessions, never()).forceLogout("self-jti");
        }

        @Test
        @DisplayName("应委托")
        void shouldDelegate() {
            Jwt jwt = Jwt.withTokenValue("token").header("alg", "none")
                    .claim("jti", "self-jti")
                    .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60))
                    .build();
            TestingAuthenticationToken auth =
                    new TestingAuthenticationToken("alice", jwt);
            auth.setAuthenticated(true);
            SecurityContextHolder.getContext().setAuthentication(auth);

            service.forceLogout("other-jti");
            verify(onlineSessions).forceLogout("other-jti");
        }

        @Test
        @DisplayName("使用out认证时应允许")
        void shouldAllowWithoutAuth() {
            service.forceLogout("any");
            verify(onlineSessions).forceLogout("any");
        }
    }
}
