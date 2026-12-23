package com.eagle.auth.core.infrastructure.config;

import com.eagle.auth.core.domain.AuthErrorCode;
import com.eagle.auth.core.infrastructure.adapter.EagleUserDetailsServiceImpl;
import com.eagle.auth.core.infrastructure.security.JwtKeyProperties;
import com.eagle.common.constant.SecurityConstants;
import com.eagle.common.dto.EagleUser;
import com.eagle.common.exception.ForbiddenException;
import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.common.tenant.TenantProperties;
import com.eagle.common.tenant.TenantRuntime;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.oidc.OidcScopes;
import org.springframework.security.oauth2.core.oidc.endpoint.OidcParameterNames;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.token.JwtEncodingContext;
import org.springframework.security.oauth2.server.authorization.token.OAuth2TokenCustomizer;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("jwtTokenCustomizer 多租户声明签发与 refresh_token 复核测试")
class JwtTokenCustomizerTenantTest {

    @Mock
    private EagleUserDetailsServiceImpl userDetailsService;

    private OAuth2TokenCustomizer<JwtEncodingContext> customizer;

    @BeforeEach
    void setUp() {
        customizer = new OAuth2TokenConfig(new JwtKeyProperties()).jwtTokenCustomizer(userDetailsService);
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
        TenantRuntime.reset();
    }

    private void enableMultiTenancy() {
        TenantProperties props = new TenantProperties();
        props.setEnabled(true);
        TenantRuntime.configureForTest(props);
    }

    private RegisteredClient webClient() {
        return RegisteredClient.withId("web-1")
                .clientId("eagleWeb")
                .clientAuthenticationMethod(ClientAuthenticationMethod.NONE)
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .authorizationGrantType(AuthorizationGrantType.REFRESH_TOKEN)
                .redirectUri("http://localhost/cb")
                .scope(OidcScopes.OPENID)
                .build();
    }

    @Test
    @DisplayName("enabled=false 时即使 EagleUser 带有或未带 tenantId，都不写入 tenant_id claim")
    void shouldOmitTenantClaimWhenDisabled() {
        EagleUser user = new EagleUser(7L, "alice", "", "Alice", null, null,
                List.of(new SimpleGrantedAuthority("ROLE_user")), "0");
        when(userDetailsService.loadUserByUsername("alice")).thenReturn(user);

        JwtEncodingContext context = JwtEncodingContext.with(
                        JwsHeader.with(SignatureAlgorithm.RS256), JwtClaimsSet.builder())
                .registeredClient(webClient())
                .principal(new UsernamePasswordAuthenticationToken("alice", null, List.of()))
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .tokenType(OAuth2TokenType.ACCESS_TOKEN)
                .authorizedScopes(Set.of(OidcScopes.OPENID))
                .build();

        customizer.customize(context);

        assertThat(context.getClaims().build().getClaims())
                .doesNotContainKey(SecurityConstants.DETAILS_TENANT_ID);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("账号在登录后被冻结时，单租户和多租户均不得续签旧授权")
    void shouldRejectRefreshWhenAccountFrozen(boolean multiTenant) {
        var frozen = new EagleUser(7L, "alice", "", "Alice", null, null,
                false, true, true, false, List.of(new SimpleGrantedAuthority("ROLE_admin")));
        if (multiTenant) {
            enableMultiTenancy();
            when(userDetailsService.loadUserByUsernameAndTenant("alice", null)).thenReturn(frozen);
        } else {
            when(userDetailsService.loadUserByUsername("alice")).thenReturn(frozen);
        }
        var context = JwtEncodingContext.with(JwsHeader.with(SignatureAlgorithm.RS256), JwtClaimsSet.builder())
                .registeredClient(webClient())
                .principal(new UsernamePasswordAuthenticationToken("alice", null, List.of()))
                .authorizationGrantType(AuthorizationGrantType.REFRESH_TOKEN)
                .tokenType(OAuth2TokenType.ACCESS_TOKEN)
                .authorizedScopes(Set.of(OidcScopes.OPENID))
                .build();

        assertThatThrownBy(() -> customizer.customize(context))
                .isInstanceOfSatisfying(OAuth2AuthenticationException.class,
                        ex -> assertThat(ex.getError().getErrorCode()).isEqualTo(OAuth2ErrorCodes.INVALID_GRANT));
    }

    @Test
    @DisplayName("enabled=true 时 access_token 与 id_token 均写入当前租户 tenant_id")
    void shouldWriteTenantClaimToAccessAndIdTokensWhenEnabled() {
        enableMultiTenancy();
        EagleUser user = new EagleUser(7L, "alice", "", "Alice", null, null,
                List.of(new SimpleGrantedAuthority("ROLE_admin")), "t_acme");
        when(userDetailsService.loadUserByUsernameAndTenant("alice", "t_acme")).thenReturn(user);

        TenantContextHolder.runAsTenant("t_acme", () -> {
            JwtEncodingContext accessCtx = JwtEncodingContext.with(
                            JwsHeader.with(SignatureAlgorithm.RS256), JwtClaimsSet.builder())
                    .registeredClient(webClient())
                    .principal(new UsernamePasswordAuthenticationToken("alice", null, List.of()))
                    .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                    .tokenType(OAuth2TokenType.ACCESS_TOKEN)
                    .authorizedScopes(Set.of(OidcScopes.OPENID))
                    .build();
            customizer.customize(accessCtx);
            assertThat(accessCtx.getClaims().build().getClaimAsString(SecurityConstants.DETAILS_TENANT_ID))
                    .isEqualTo("t_acme");

            JwtEncodingContext idCtx = JwtEncodingContext.with(
                            JwsHeader.with(SignatureAlgorithm.RS256), JwtClaimsSet.builder())
                    .registeredClient(webClient())
                    .principal(new UsernamePasswordAuthenticationToken("alice", null, List.of()))
                    .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                    .tokenType(new OAuth2TokenType(OidcParameterNames.ID_TOKEN))
                    .authorizedScopes(Set.of(OidcScopes.OPENID))
                    .build();
            customizer.customize(idCtx);
            assertThat(idCtx.getClaims().build().getClaimAsString(SecurityConstants.DETAILS_TENANT_ID))
                    .isEqualTo("t_acme");
        });
    }

    @Test
    @DisplayName("refresh_token 读取上一版 access_token 的 tenant_id 并重新校验租户权限；无权限时拒绝续期")
    void shouldReverifyPreviousTenantOnRefreshAndDenyWhenRevoked() {
        enableMultiTenancy();
        RegisteredClient client = webClient();
        OAuth2AccessToken prevAccessToken = new OAuth2AccessToken(
                OAuth2AccessToken.TokenType.BEARER, "old-token",
                Instant.now().minusSeconds(60), Instant.now().plusSeconds(300), Set.of(OidcScopes.OPENID));
        OAuth2Authorization previousAuth = OAuth2Authorization.withRegisteredClient(client)
                .principalName("alice")
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .token(prevAccessToken, md -> md.put(OAuth2Authorization.Token.CLAIMS_METADATA_NAME,
                        Map.of(SecurityConstants.DETAILS_TENANT_ID, "t_acme")))
                .build();

        EagleUser refreshed = new EagleUser(7L, "alice", "", "Alice", null, null,
                List.of(new SimpleGrantedAuthority("ROLE_editor")), "t_acme");
        when(userDetailsService.loadUserByUsernameAndTenant("alice", "t_acme")).thenReturn(refreshed);

        JwtEncodingContext refreshCtx = JwtEncodingContext.with(
                        JwsHeader.with(SignatureAlgorithm.RS256), JwtClaimsSet.builder())
                .registeredClient(client)
                .principal(new UsernamePasswordAuthenticationToken("alice", null, List.of()))
                .authorization(previousAuth)
                .authorizationGrantType(AuthorizationGrantType.REFRESH_TOKEN)
                .tokenType(OAuth2TokenType.ACCESS_TOKEN)
                .authorizedScopes(Set.of(OidcScopes.OPENID))
                .build();

        customizer.customize(refreshCtx);
        assertThat(refreshCtx.getClaims().build().getClaimAsString(SecurityConstants.DETAILS_TENANT_ID))
                .isEqualTo("t_acme");
        assertThat(refreshCtx.getClaims().build().getClaimAsStringList(SecurityConstants.DETAILS_ROLES))
                .containsExactly("editor");

        // 租户停用或成员被禁用后 refresh 必须失败
        org.mockito.Mockito.doThrow(new ForbiddenException(AuthErrorCode.IDENTITY_BLACKLISTED, "tenant suspended"))
                .when(userDetailsService).loadUserByUsernameAndTenant("alice", "t_acme");
        assertThatThrownBy(() -> customizer.customize(refreshCtx))
                .isInstanceOfSatisfying(OAuth2AuthenticationException.class,
                        ex -> assertThat(ex.getError().getErrorCode()).isEqualTo(OAuth2ErrorCodes.ACCESS_DENIED));

        // 黑名单 ServiceException 应映射为 access_denied，依赖不可用 ServiceException 映射为 temporarily_unavailable
        org.mockito.Mockito.doThrow(AuthErrorCode.IDENTITY_BLACKLISTED.toServiceException())
                .when(userDetailsService).loadUserByUsernameAndTenant("alice", "t_acme");
        assertThatThrownBy(() -> customizer.customize(refreshCtx))
                .isInstanceOfSatisfying(OAuth2AuthenticationException.class,
                        ex -> assertThat(ex.getError().getErrorCode()).isEqualTo(OAuth2ErrorCodes.ACCESS_DENIED));

        org.mockito.Mockito.doThrow(com.eagle.common.exception.codes.CommonErrorCode.SERVICE_UNAVAILABLE.toServiceException())
                .when(userDetailsService).loadUserByUsernameAndTenant("alice", "t_acme");
        assertThatThrownBy(() -> customizer.customize(refreshCtx))
                .isInstanceOfSatisfying(OAuth2AuthenticationException.class,
                        ex -> assertThat(ex.getError().getErrorCode()).isEqualTo(OAuth2ErrorCodes.TEMPORARILY_UNAVAILABLE));
    }

    @Test
    @DisplayName("单租户模式下已注销或黑名单账号换票应返回标准 OAuth2 异常而非 500")
    void shouldTranslateExceptionsWhenMultiTenancyDisabled() {
        var ctx = JwtEncodingContext.with(JwsHeader.with(SignatureAlgorithm.RS256), JwtClaimsSet.builder())
                .registeredClient(webClient())
                .principal(new UsernamePasswordAuthenticationToken("deleted", null, List.of()))
                .authorizationGrantType(AuthorizationGrantType.REFRESH_TOKEN)
                .tokenType(OAuth2TokenType.ACCESS_TOKEN)
                .authorizedScopes(Set.of(OidcScopes.OPENID))
                .build();
        when(userDetailsService.loadUserByUsername("deleted"))
                .thenThrow(AuthErrorCode.ACCOUNT_NOT_FOUND.toNotFoundException());
        assertThatThrownBy(() -> customizer.customize(ctx))
                .isInstanceOfSatisfying(OAuth2AuthenticationException.class,
                        ex -> assertThat(ex.getError().getErrorCode()).isEqualTo(OAuth2ErrorCodes.ACCESS_DENIED));
    }
}
