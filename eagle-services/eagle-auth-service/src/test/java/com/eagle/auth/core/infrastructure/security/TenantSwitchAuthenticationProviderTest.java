package com.eagle.auth.core.infrastructure.security;

import com.eagle.auth.core.application.support.BlacklistChecker;
import com.eagle.auth.core.domain.AuthErrorCode;
import com.eagle.auth.core.domain.model.Account;
import com.eagle.auth.core.domain.model.enums.AccountStatus;
import com.eagle.auth.core.domain.model.valueobject.ProfileHints;
import com.eagle.auth.core.domain.repository.AccountRepository;
import com.eagle.auth.core.infrastructure.adapter.EagleUserDetailsServiceImpl;
import com.eagle.common.constant.SecurityConstants;
import com.eagle.common.dto.EagleUser;
import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.common.tenant.TenantProperties;
import com.eagle.common.tenant.TenantRuntime;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.OAuth2RefreshToken;
import org.springframework.security.oauth2.core.oidc.OidcScopes;
import org.springframework.security.oauth2.core.oidc.endpoint.OidcParameterNames;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AccessTokenAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2ClientAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.context.AuthorizationServerContext;
import org.springframework.security.oauth2.server.authorization.context.AuthorizationServerContextHolder;
import org.springframework.security.oauth2.server.authorization.settings.AuthorizationServerSettings;
import org.springframework.security.oauth2.server.authorization.token.OAuth2TokenContext;
import org.springframework.security.oauth2.server.authorization.token.OAuth2TokenGenerator;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("TenantSwitchAuthenticationProvider 单元测试")
class TenantSwitchAuthenticationProviderTest {

    @Mock
    private BlacklistAwareJwtDecoder jwtDecoder;
    @Mock
    private AccountRepository accountRepository;
    @Mock
    private BlacklistChecker blacklistChecker;
    @Mock
    private EagleUserDetailsServiceImpl userDetailsService;
    @Mock
    private OAuth2AuthorizationService authorizationService;
    @Mock
    private OAuth2TokenGenerator<org.springframework.security.oauth2.core.OAuth2Token> tokenGenerator;

    private TenantSwitchAuthenticationProvider provider;

    @BeforeEach
    void setUp() {
        provider = new TenantSwitchAuthenticationProvider(
                org.mockito.Mockito.mock(TenantSelectionStore.class), jwtDecoder, accountRepository, blacklistChecker,
                userDetailsService, authorizationService, tokenGenerator);
        AuthorizationServerContextHolder.setContext(new AuthorizationServerContext() {
            @Override
            public String getIssuer() {
                return "https://auth.example.test";
            }

            @Override
            public AuthorizationServerSettings getAuthorizationServerSettings() {
                return AuthorizationServerSettings.builder().issuer("https://auth.example.test").build();
            }
        });
    }

    @AfterEach
    void tearDown() {
        AuthorizationServerContextHolder.resetContext();
        TenantContextHolder.clear();
        TenantRuntime.reset();
    }

    private void enableMultiTenancy() {
        TenantProperties props = new TenantProperties();
        props.setEnabled(true);
        TenantRuntime.configureForTest(props);
    }

    private static RegisteredClient clientWithTenantSwitch() {
        return RegisteredClient.withId("c1")
                .clientId("eagleWeb")
                .clientAuthenticationMethod(ClientAuthenticationMethod.NONE)
                .authorizationGrantType(TenantSwitchAuthenticationToken.TENANT_SWITCH)
                .authorizationGrantType(AuthorizationGrantType.REFRESH_TOKEN)
                .scope(OidcScopes.OPENID)
                .scope(OidcScopes.PROFILE)
                .build();
    }

    private static TenantSwitchAuthenticationToken switchToken(RegisteredClient client, String targetTenantId) {
        OAuth2ClientAuthenticationToken clientPrincipal =
                new OAuth2ClientAuthenticationToken(client, ClientAuthenticationMethod.NONE, null);
        return new TenantSwitchAuthenticationToken(
                "old-jwt", targetTenantId, Set.of(OidcScopes.OPENID), clientPrincipal, Map.of());
    }

    private static Jwt userJwt(String username) {
        return Jwt.withTokenValue("old-jwt")
                .header("alg", "RS256")
                .subject(username)
                .claim(SecurityConstants.DETAILS_USERNAME, username)
                .claim(SecurityConstants.DETAILS_USER_ID, 42L)
                .build();
    }

    private static Account activeAccount(String username) {
        Account account = Account.create(username, "enc", null, new ProfileHints(null, null, null));
        ReflectionTestUtils.setField(account, "id", 42L);
        return account;
    }

    @Test
    @DisplayName("enabled=false 时拒绝 tenant_switch 授权请求")
    void shouldRejectWhenMultiTenancyDisabled() {
        assertThatThrownBy(() -> provider.authenticate(switchToken(clientWithTenantSwitch(), "t_acme")))
                .isInstanceOfSatisfying(OAuth2AuthenticationException.class,
                        ex -> assertThat(ex.getError().getErrorCode()).isEqualTo(OAuth2ErrorCodes.UNSUPPORTED_GRANT_TYPE));
        verifyNoInteractions(jwtDecoder, accountRepository, authorizationService);
    }

    @Test
    @DisplayName("拒绝机器客户端令牌与被黑名单/冻结的账号")
    void shouldRejectMachineTokenFrozenAndBlacklistedAccount() {
        enableMultiTenancy();
        RegisteredClient client = clientWithTenantSwitch();

        // 1) 机器令牌
        Jwt machineJwt = Jwt.withTokenValue("svc-jwt")
                .header("alg", "RS256")
                .claim(SecurityConstants.TOKEN_USE, SecurityConstants.SERVICE_TOKEN)
                .build();
        when(jwtDecoder.decode("old-jwt")).thenReturn(machineJwt);
        assertThatThrownBy(() -> provider.authenticate(switchToken(client, "t_acme")))
                .isInstanceOfSatisfying(OAuth2AuthenticationException.class,
                        ex -> assertThat(ex.getError().getErrorCode()).isEqualTo(OAuth2ErrorCodes.INVALID_GRANT));

        // 2) 吊销令牌
        when(jwtDecoder.decode("old-jwt")).thenThrow(new BadJwtException("revoked"));
        assertThatThrownBy(() -> provider.authenticate(switchToken(client, "t_acme")))
                .isInstanceOfSatisfying(OAuth2AuthenticationException.class,
                        ex -> assertThat(ex.getError().getErrorCode()).isEqualTo(OAuth2ErrorCodes.INVALID_GRANT));

        // 3) 冻结账号
        doReturn(userJwt("alice")).when(jwtDecoder).decode("old-jwt");
        Account frozen = activeAccount("alice");
        ReflectionTestUtils.setField(frozen, "status", AccountStatus.FROZEN);
        when(accountRepository.findByUsername("alice")).thenReturn(Optional.of(frozen));
        assertThatThrownBy(() -> provider.authenticate(switchToken(client, "t_acme")))
                .isInstanceOfSatisfying(OAuth2AuthenticationException.class,
                        ex -> assertThat(ex.getError().getErrorCode()).isEqualTo("account_frozen"));

        // 4) 黑名单账号
        Account active = activeAccount("alice");
        when(accountRepository.findByUsername("alice")).thenReturn(Optional.of(active));
        doThrow(AuthErrorCode.IDENTITY_BLACKLISTED.toForbiddenException())
                .when(blacklistChecker).checkAccount(42L);
        assertThatThrownBy(() -> provider.authenticate(switchToken(client, "t_acme")))
                .isInstanceOfSatisfying(OAuth2AuthenticationException.class,
                        ex -> assertThat(ex.getError().getErrorCode()).isEqualTo(OAuth2ErrorCodes.ACCESS_DENIED));
    }

    @Test
    @DisplayName("无权进入目标租户时抛出 access_denied")
    void shouldDenyWhenTargetTenantUnauthorized() {
        enableMultiTenancy();
        when(jwtDecoder.decode("old-jwt")).thenReturn(userJwt("alice"));
        when(accountRepository.findByUsername("alice")).thenReturn(Optional.of(activeAccount("alice")));
        when(userDetailsService.loadUserByUsernameAndTenant("alice", "t_other"))
                .thenThrow(AuthErrorCode.TENANT_SWITCH_ACCESS_DENIED.toForbiddenException());

        assertThatThrownBy(() -> provider.authenticate(switchToken(clientWithTenantSwitch(), "t_other")))
                .isInstanceOfSatisfying(OAuth2AuthenticationException.class,
                        ex -> assertThat(ex.getError().getErrorCode()).isEqualTo(OAuth2ErrorCodes.ACCESS_DENIED));
    }

    @Test
    @DisplayName("成功切换租户时签发包含新 tenant_id 的 access/refresh/id_token 并持久化 OAuth2Authorization")
    void shouldIssueTokensAndSaveAuthorizationOnValidTenantSwitch() {
        enableMultiTenancy();
        when(jwtDecoder.decode("old-jwt")).thenReturn(userJwt("alice"));
        when(accountRepository.findByUsername("alice")).thenReturn(Optional.of(activeAccount("alice")));
        EagleUser targetUser = new EagleUser(
                42L, "alice", "", "Alice", null, null,
                List.of(new SimpleGrantedAuthority("ROLE_admin")), "t_acme");
        when(userDetailsService.loadUserByUsernameAndTenant("alice", "t_acme")).thenReturn(targetUser);

        Instant now = Instant.now();
        when(tokenGenerator.generate(any(OAuth2TokenContext.class))).thenAnswer(inv -> {
            OAuth2TokenContext ctx = inv.getArgument(0);
            // 校验签发阶段 TenantContextHolder 已被切换为目标租户
            assertThat(TenantContextHolder.getTenantId()).isEqualTo("t_acme");
            if (OAuth2TokenType.ACCESS_TOKEN.equals(ctx.getTokenType())) {
                return Jwt.withTokenValue("new-access-jwt")
                        .header("alg", "RS256")
                        .issuedAt(now)
                        .expiresAt(now.plusSeconds(3600))
                        .claim(SecurityConstants.DETAILS_TENANT_ID, "t_acme")
                        .claim(SecurityConstants.DETAILS_ROLES, List.of("admin"))
                        .build();
            }
            if (OAuth2TokenType.REFRESH_TOKEN.equals(ctx.getTokenType())) {
                return new OAuth2RefreshToken("new-refresh-token", now, now.plusSeconds(86400));
            }
            if (OidcParameterNames.ID_TOKEN.equals(ctx.getTokenType().getValue())) {
                return Jwt.withTokenValue("new-id-jwt")
                        .header("alg", "RS256")
                        .issuedAt(now)
                        .expiresAt(now.plusSeconds(3600))
                        .claim("sub", "alice")
                        .claim(SecurityConstants.DETAILS_TENANT_ID, "t_acme")
                        .build();
            }
            return null;
        });

        OAuth2AccessTokenAuthenticationToken result = (OAuth2AccessTokenAuthenticationToken)
                provider.authenticate(switchToken(clientWithTenantSwitch(), "t_acme"));

        assertThat(result.getAccessToken().getTokenValue()).isEqualTo("new-access-jwt");
        assertThat(result.getRefreshToken()).isNotNull();
        assertThat(result.getRefreshToken().getTokenValue()).isEqualTo("new-refresh-token");

        ArgumentCaptor<OAuth2Authorization> authCaptor = ArgumentCaptor.forClass(OAuth2Authorization.class);
        verify(authorizationService).save(authCaptor.capture());
        OAuth2Authorization saved = authCaptor.getValue();
        assertThat(saved.getPrincipalName()).isEqualTo("alice");
        assertThat(saved.getAuthorizationGrantType()).isEqualTo(TenantSwitchAuthenticationToken.TENANT_SWITCH);
        OAuth2Authorization.Token<OAuth2AccessToken> storedAccess = saved.getToken(OAuth2AccessToken.class);
        assertThat(storedAccess).isNotNull();
        assertThat(storedAccess.getClaims()).containsEntry(SecurityConstants.DETAILS_TENANT_ID, "t_acme");
        assertThat(TenantContextHolder.getTenantId()).isNull();
    }
}
