package com.eagle.auth.core.infrastructure.config;

import com.eagle.auth.core.domain.port.OnlineUserPort;
import com.eagle.common.constant.SecurityConstants;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.OAuth2RefreshToken;
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("RevocableAuthorizationService")
class RevocableAuthorizationServiceTest {

    @Mock
    OAuth2AuthorizationService delegate;
    @Mock
    JdbcOperations jdbc;
    @Mock
    OnlineUserPort sessions;
    @InjectMocks
    RevocableAuthorizationService service;

    private static OAuth2Authorization authorization(String id, String jti, boolean invalidated) {
        RegisteredClient client = RegisteredClient.withId("c-1")
                .clientId("eagleWeb")
                .authorizationGrantType(AuthorizationGrantType.REFRESH_TOKEN)
                .build();
        OAuth2AccessToken access = new OAuth2AccessToken(
                OAuth2AccessToken.TokenType.BEARER, "access-val",
                Instant.now(), Instant.now().plusSeconds(3600), Set.of("openid"));
        OAuth2RefreshToken refresh = new OAuth2RefreshToken(
                "refresh-val", Instant.now(), Instant.now().plusSeconds(86400));
        return OAuth2Authorization.withRegisteredClient(client)
                .id(id)
                .principalName("alice")
                .authorizationGrantType(AuthorizationGrantType.REFRESH_TOKEN)
                .token(access, md -> {
                    md.put(OAuth2Authorization.Token.CLAIMS_METADATA_NAME,
                            Map.of("jti", jti, SecurityConstants.DETAILS_USER_ID, 42L));
                    md.put(OAuth2Authorization.Token.INVALIDATED_METADATA_NAME, invalidated);
                })
                .refreshToken(refresh)
                .build();
    }

    @Test
    @DisplayName("刷新续期覆写 eagle_access_jti 时应同步撤销旧访问令牌")
    @SuppressWarnings("unchecked")
    void shouldRevokePreviousAccessTokenWhenRefreshed() {
        when(jdbc.query(anyString(), any(RowMapper.class), eq("auth-1")))
                .thenReturn(List.of("old-jti"));

        service.save(authorization("auth-1", "new-jti", false));

        verify(delegate).save(any());
        verify(jdbc).update("UPDATE oauth2_authorization SET eagle_access_jti = ? WHERE id = ?", "new-jti", "auth-1");
        verify(sessions).forceLogout("old-jti");
    }

    @Test
    @DisplayName("首次签发无旧 JTI 时不应误触发强退")
    @SuppressWarnings("unchecked")
    void shouldNotForceLogoutOnInitialIssuance() {
        when(jdbc.query(anyString(), any(RowMapper.class), eq("auth-2")))
                .thenReturn(List.of());

        service.save(authorization("auth-2", "first-jti", false));

        verify(delegate).save(any());
        verify(sessions, never()).forceLogout(any());
    }

    @Test
    @DisplayName("主动撤销令牌应通过 forceLogoutByUser 保留用户登出审计上下文")
    void shouldUseUserLogoutAuditWhenInvalidated() {
        service.save(authorization("auth-3", "revoked-jti", true));

        verify(sessions).forceLogoutByUser(eq("revoked-jti"), eq(42L), any());
        verify(delegate).remove(any());
    }
}
