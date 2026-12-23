package com.eagle.auth.core.infrastructure.security;

import com.eagle.auth.core.domain.port.OnlineUserInfo;
import com.eagle.auth.core.domain.port.OnlineUserPort;
import com.eagle.common.constant.SecurityConstants;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AccessTokenAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2ClientAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;

import java.time.Instant;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class TokenTrackingHandlerTest {

    @Mock
    OnlineUserPort onlineUserPort;
    @Mock
    OAuth2AuthorizationService authorizationService;
    @Mock
    TenantSelectionStore selections;
    @InjectMocks
    TokenTrackingHandler handler;

    @Test
    @DisplayName("会话登记失败与刷新授权不会覆盖最近成功切换的租户")
    void shouldConfirmSelectionOnlyWhenSwitchSessionSucceeds() throws Exception {
        var claims = Map.<String, Object>of("jti", "fixture", SecurityConstants.DETAILS_USER_ID, 72L,
                SecurityConstants.DETAILS_TENANT_ID, "blue");
        var token = buildTokenAuth("fixture", "fixture", claims, Instant.now().plusSeconds(300));
        var saved = OAuth2Authorization.withRegisteredClient(token.getRegisteredClient())
                .principalName("fixture").authorizationGrantType(TenantSwitchAuthenticationToken.TENANT_SWITCH)
                .attribute(TenantSelectionStore.ORDER, 13L)
                .token(token.getAccessToken(), md -> md.put(OAuth2Authorization.Token.CLAIMS_METADATA_NAME, claims))
                .build();
        when(authorizationService.findByToken("fixture", OAuth2TokenType.ACCESS_TOKEN)).thenReturn(saved);
        var request = new MockHttpServletRequest();
        request.setParameter("grant_type", "refresh_token");
        handler.onAuthenticationSuccess(request, new MockHttpServletResponse(), token);
        org.mockito.Mockito.verifyNoInteractions(selections);
        request.setParameter("grant_type", "tenant_switch");
        org.mockito.Mockito.doThrow(new IllegalStateException()).doNothing()
                .when(onlineUserPort).trackLogin(org.mockito.ArgumentMatchers.any());
        var failed = new MockHttpServletResponse();
        handler.onAuthenticationSuccess(request, failed, token);
        org.assertj.core.api.Assertions.assertThat(failed.getStatus()).isEqualTo(503);
        org.mockito.Mockito.verifyNoInteractions(selections);
        handler.onAuthenticationSuccess(request, new MockHttpServletResponse(), token);
        verify(selections).confirm(72L, "blue", 13);
    }

    @Test
    @DisplayName("切租确认失败返回 503 前应回滚已写入的在线会话，避免遗留幽灵会话")
    void shouldRevokeTrackedSessionWhenSelectionConfirmFails() throws Exception {
        var claims = Map.<String, Object>of("jti", "switch-jti", SecurityConstants.DETAILS_USER_ID, 72L,
                SecurityConstants.DETAILS_TENANT_ID, "blue");
        var token = buildTokenAuth("switch-tok", "alice", claims, Instant.now().plusSeconds(300));
        var saved = OAuth2Authorization.withRegisteredClient(token.getRegisteredClient())
                .principalName("alice").authorizationGrantType(TenantSwitchAuthenticationToken.TENANT_SWITCH)
                .attribute(TenantSelectionStore.ORDER, 21L)
                .token(token.getAccessToken(), md -> md.put(OAuth2Authorization.Token.CLAIMS_METADATA_NAME, claims))
                .build();
        when(authorizationService.findByToken("switch-tok", OAuth2TokenType.ACCESS_TOKEN)).thenReturn(saved);
        doThrow(new RuntimeException("db timeout")).when(selections).confirm(72L, "blue", 21L);

        var request = new MockHttpServletRequest();
        request.setParameter("grant_type", "tenant_switch");
        var response = new MockHttpServletResponse();
        handler.onAuthenticationSuccess(request, response, token);

        assertThat(response.getStatus()).isEqualTo(503);
        verify(onlineUserPort).trackLogin(any());
        verify(onlineUserPort).forceLogout("switch-jti");
    }

    @AfterEach
    void cleanup() {
        ClientIpHolder.clear();
    }

    /**
     * 构造一个带 metadata claims 的 OAuth2Authorization，用于 TokenTrackingHandler
     * 通过 OAuth2AuthorizationService.findByToken(...) 二次查询取 jti / sub。
     */
    private OAuth2AccessTokenAuthenticationToken buildTokenAuth(String tokenValue,
                                                                String username,
                                                                Map<String, Object> claims,
                                                                Instant expiresAt) {
        OAuth2AccessToken accessToken = new OAuth2AccessToken(
                OAuth2AccessToken.TokenType.BEARER,
                tokenValue,
                Instant.now(),
                expiresAt,
                Set.of("openid", "profile"));

        RegisteredClient client = RegisteredClient.withId("client-id-1")
                .clientId("eagleWeb")
                .authorizationGrantType(new AuthorizationGrantType("password"))
                .build();
        OAuth2ClientAuthenticationToken principal = new OAuth2ClientAuthenticationToken(
                client, ClientAuthenticationMethod.NONE, null);

        OAuth2Authorization authorization = OAuth2Authorization.withRegisteredClient(client)
                .principalName(username)
                .authorizationGrantType(new AuthorizationGrantType("password"))
                .token(accessToken, md -> md.put(
                        OAuth2Authorization.Token.CLAIMS_METADATA_NAME, claims))
                .build();
        when(authorizationService.findByToken(tokenValue, OAuth2TokenType.ACCESS_TOKEN))
                .thenReturn(authorization);

        return new OAuth2AccessTokenAuthenticationToken(
                client, principal, accessToken, null, Map.of("scope", "openid"));
    }

    @Nested
    @DisplayName("onAuthenticationSuccess")
    class Success {

        @Test
        @DisplayName("应写入响应并追踪")
        void shouldWriteResponseAndTrack() throws Exception {
            Instant expiresAt = Instant.now().plusSeconds(3600);
            OAuth2AccessTokenAuthenticationToken tokenAuth = buildTokenAuth(
                    "header.payload.sig", "alice",
                    Map.of("jti", "jti-1", "sub", "alice", SecurityConstants.DETAILS_USER_ID, 200L), expiresAt);

            MockHttpServletRequest request = new MockHttpServletRequest();
            request.setRemoteAddr("10.0.0.1");
            ClientIpHolder.set("10.0.0.1");
            request.addHeader("User-Agent",
                    "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120 Safari/537.36");
            MockHttpServletResponse response = new MockHttpServletResponse();

            handler.onAuthenticationSuccess(request, response, tokenAuth);

            String body = response.getContentAsString();
            assertTrue(body.contains("access_token"), "body: " + body);
            assertTrue(body.contains("Bearer"));

            ArgumentCaptor<OnlineUserInfo> captor = ArgumentCaptor.forClass(OnlineUserInfo.class);
            verify(onlineUserPort).trackLogin(captor.capture());
            OnlineUserInfo info = captor.getValue();
            assertEquals("jti-1", info.tokenId());
            assertEquals(200L, info.userId());
            assertEquals("alice", info.username());
            assertEquals("10.0.0.1", info.ip());
            assertEquals("Chrome", info.browser());
            assertEquals("macOS", info.os());
        }

        @Test
        @DisplayName("机器令牌正常返回且不会创建在线用户")
        void shouldReturnMachineTokenWithoutTrackingAnOnlineUser() throws Exception {
            Instant expiresAt = Instant.now().plusSeconds(300);
            OAuth2AccessTokenAuthenticationToken token = buildTokenAuth(
                    "test-service-token", "auth-to-system", Map.of("jti", "service-jti"), expiresAt);
            OAuth2Authorization authorization = OAuth2Authorization.withRegisteredClient(token.getRegisteredClient())
                    .principalName("auth-to-system")
                    .authorizationGrantType(AuthorizationGrantType.CLIENT_CREDENTIALS)
                    .token(token.getAccessToken(), metadata -> metadata.put(
                            OAuth2Authorization.Token.CLAIMS_METADATA_NAME, Map.of("jti", "service-jti")))
                    .build();
            when(authorizationService.findByToken("test-service-token", OAuth2TokenType.ACCESS_TOKEN))
                    .thenReturn(authorization);
            MockHttpServletResponse response = new MockHttpServletResponse();

            handler.onAuthenticationSuccess(new MockHttpServletRequest(), response, token);

            assertThat(response.getContentAsString()).contains("test-service-token");
            verify(onlineUserPort, never()).trackLogin(any());
        }

        @Test
        @DisplayName("应Use客户端IPHolder")
        void shouldUseClientIpHolder() throws Exception {
            OAuth2AccessTokenAuthenticationToken tokenAuth = buildTokenAuth(
                    "h.p.s", "bob", Map.of("jti", "jti-2", "sub", "bob"),
                    Instant.now().plusSeconds(60));
            MockHttpServletRequest request = new MockHttpServletRequest();
            request.setRemoteAddr("10.0.0.99");
            ClientIpHolder.set("203.0.113.5");

            handler.onAuthenticationSuccess(request, new MockHttpServletResponse(), tokenAuth);

            ArgumentCaptor<OnlineUserInfo> captor = ArgumentCaptor.forClass(OnlineUserInfo.class);
            verify(onlineUserPort).trackLogin(captor.capture());
            assertEquals("203.0.113.5", captor.getValue().ip());
        }

        @Test
        @DisplayName("无JTI时应跳过")
        void shouldSkipWhenNoJti() throws Exception {
            OAuth2AccessTokenAuthenticationToken tokenAuth = buildTokenAuth(
                    "h.p.s", "alice", Map.of("sub", "alice"),
                    Instant.now().plusSeconds(60));
            handler.onAuthenticationSuccess(new MockHttpServletRequest(),
                    new MockHttpServletResponse(), tokenAuth);
            verify(onlineUserPort, never()).trackLogin(any());
        }

        @Test
        @DisplayName("应忽略非O认证2认证")
        void shouldIgnoreNonOAuth2Auth() throws Exception {
            MockHttpServletResponse response = new MockHttpServletResponse();
            handler.onAuthenticationSuccess(new MockHttpServletRequest(), response,
                    new TestingAuthenticationToken("u", "p"));
            assertEquals(0, response.getContentAsByteArray().length);
            verify(onlineUserPort, never()).trackLogin(any());
        }

        @Test
        @DisplayName("会话登记失败时不得写出令牌")
        void shouldRejectIssuanceWhenTrackingFails() throws Exception {
            OAuth2AccessTokenAuthenticationToken tokenAuth = buildTokenAuth(
                    "h.p.s", "u", Map.of("jti", "jti-x", "sub", "u"),
                    Instant.now().plusSeconds(60));
            doThrow(new RuntimeException("boom")).when(onlineUserPort).trackLogin(any());

            MockHttpServletResponse response = new MockHttpServletResponse();
            assertDoesNotThrow(() -> handler.onAuthenticationSuccess(
                    new MockHttpServletRequest(), response, tokenAuth));
            assertEquals(503, response.getStatus());
            assertTrue(response.getContentAsString().isEmpty());
        }

        @Test
        @DisplayName("Authz缺失时应跳过")
        void shouldSkipWhenAuthzMissing() throws Exception {
            String tokenValue = "no-authz";
            OAuth2AccessToken accessToken = new OAuth2AccessToken(
                    OAuth2AccessToken.TokenType.BEARER, tokenValue,
                    Instant.now(), Instant.now().plusSeconds(60),
                    Set.of("openid"));
            RegisteredClient client = RegisteredClient.withId("c")
                    .clientId("eagleWeb")
                    .authorizationGrantType(new AuthorizationGrantType("password"))
                    .build();
            OAuth2ClientAuthenticationToken principal = new OAuth2ClientAuthenticationToken(
                    client, ClientAuthenticationMethod.NONE, null);
            OAuth2AccessTokenAuthenticationToken tokenAuth =
                    new OAuth2AccessTokenAuthenticationToken(
                            client, principal, accessToken, null, Map.of());
            when(authorizationService.findByToken(eq(tokenValue), eq(OAuth2TokenType.ACCESS_TOKEN)))
                    .thenReturn(null);

            handler.onAuthenticationSuccess(new MockHttpServletRequest(),
                    new MockHttpServletResponse(), tokenAuth);

            verify(onlineUserPort, never()).trackLogin(any());
        }

        @Test
        @DisplayName("claims 包含 tenant_id 时应写入 OnlineUserInfo.tenantId")
        void shouldTrackTenantIdWhenPresentInClaims() throws Exception {
            OAuth2AccessTokenAuthenticationToken tokenAuth = buildTokenAuth(
                    "h.p.s", "alice",
                    Map.of("jti", "jti-t1", SecurityConstants.DETAILS_USER_ID, 77L,
                            SecurityConstants.DETAILS_TENANT_ID, "t_acme"),
                    Instant.now().plusSeconds(300));

            handler.onAuthenticationSuccess(new MockHttpServletRequest(),
                    new MockHttpServletResponse(), tokenAuth);

            ArgumentCaptor<OnlineUserInfo> captor = ArgumentCaptor.forClass(OnlineUserInfo.class);
            verify(onlineUserPort).trackLogin(captor.capture());
            assertThat(captor.getValue().tenantId()).isEqualTo("t_acme");
        }
    }

    @Test
    @DisplayName("用户代理缺失或变化时仍登记正确的会话主体，非法账号声明不建立账号索引")
    void shouldTrackSafeSessionFieldsWhenClaimsArePartial() throws Exception {
        String[][] clients = {
                {null, "Unknown", "Unknown"}, {"Edg Chrome Windows", "Edge", "Windows"},
                {"Firefox Linux", "Firefox", "Linux"}, {"Safari Mac OS X", "Safari", "macOS"},
                {"Safari iPhone", "Safari", "iOS"}, {"iPad", "Unknown", "iOS"},
                {"Android", "Unknown", "Android"}, {"other", "Unknown", "Unknown"}
        };
        for (int i = 0; i < clients.length; i++) {
            String[] client = clients[i];
            ClientIpHolder.set("127.0.0.1", client[0]);
            assertEquals(client[0], ClientIpHolder.getUserAgent());
            var auth = buildTokenAuth("test-" + i, "user", Map.of("jti", "fixture-" + i,
                    SecurityConstants.DETAILS_USER_ID, i == 0 ? " " : i == 1 ? "invalid" : "77",
                    SecurityConstants.DETAILS_TENANT_ID, i == 0 ? " " : "red"), Instant.now().plusSeconds(60));
            var request = new MockHttpServletRequest();
            if (client[0] != null) {
                request.addHeader("User-Agent", client[0]);
            }
            handler.onAuthenticationSuccess(request, new MockHttpServletResponse(), auth);
        }
        var records = ArgumentCaptor.forClass(OnlineUserInfo.class);
        verify(onlineUserPort, org.mockito.Mockito.times(clients.length)).trackLogin(records.capture());
        for (int i = 0; i < clients.length; i++) {
            var item = records.getAllValues().get(i);
            assertEquals(i < 2 ? null : Long.valueOf(77), item.userId());
            assertEquals(i == 0 ? null : "red", item.tenantId());
            assertEquals(clients[i][1], item.browser());
            assertEquals(clients[i][2], item.os());
        }
        ClientIpHolder.set("127.0.0.2", null);
        assertThat(ClientIpHolder.getUserAgent()).isNull();
    }
}
