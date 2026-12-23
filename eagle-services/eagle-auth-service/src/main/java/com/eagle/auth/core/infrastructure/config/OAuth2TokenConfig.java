package com.eagle.auth.core.infrastructure.config;

import com.eagle.auth.core.domain.AuthErrorCode;
import com.eagle.auth.core.domain.model.enums.MachineClient;
import com.eagle.auth.core.infrastructure.adapter.EagleUserDetailsServiceImpl;
import com.eagle.auth.core.infrastructure.security.JwtKeyProperties;
import com.eagle.common.constant.SecurityConstants;
import com.eagle.common.dto.EagleUser;
import com.eagle.common.exception.DomainException;
import com.eagle.common.exception.ForbiddenException;
import com.eagle.common.exception.NotFoundException;
import com.eagle.common.exception.ServiceException;
import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.common.tenant.TenantRuntime;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.SecurityContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.core.io.ClassPathResource;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.OAuth2Token;
import org.springframework.security.oauth2.core.oidc.endpoint.OidcParameterNames;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;
import org.springframework.security.oauth2.server.authorization.settings.AuthorizationServerSettings;
import org.springframework.security.oauth2.server.authorization.token.DelegatingOAuth2TokenGenerator;
import org.springframework.security.oauth2.server.authorization.token.JwtEncodingContext;
import org.springframework.security.oauth2.server.authorization.token.JwtGenerator;
import org.springframework.security.oauth2.server.authorization.token.OAuth2AccessTokenGenerator;
import org.springframework.security.oauth2.server.authorization.token.OAuth2RefreshTokenGenerator;
import org.springframework.security.oauth2.server.authorization.token.OAuth2TokenCustomizer;
import org.springframework.security.oauth2.server.authorization.token.OAuth2TokenGenerator;

import java.io.InputStream;
import java.security.KeyStore;
import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

import static com.eagle.common.constant.SecurityConstants.DETAILS_ROLES;

/**
 * JWT signing, JWK publishing, and token customization.
 */
@Slf4j
@Configuration
@RequiredArgsConstructor
public class OAuth2TokenConfig {

    private final JwtKeyProperties jwtKeyProperties;

    @Bean
    public JwtEncoder jwtEncoder(JWKSource<SecurityContext> jwkSource) {
        return new NimbusJwtEncoder(jwkSource);
    }

    @Bean
    public OAuth2TokenGenerator<? extends OAuth2Token> tokenGenerator(
            JwtEncoder jwtEncoder, OAuth2TokenCustomizer<JwtEncodingContext> jwtCustomizer) {
        JwtGenerator jwtGenerator = new JwtGenerator(jwtEncoder);
        jwtGenerator.setJwtCustomizer(jwtCustomizer);
        return new DelegatingOAuth2TokenGenerator(
                jwtGenerator,
                new OAuth2AccessTokenGenerator(),
                new OAuth2RefreshTokenGenerator());
    }

    @Bean
    public JWKSource<SecurityContext> jwkSource(Environment environment) throws Exception {
        KeyStore keyStore = KeyStore.getInstance("PKCS12");
        char[] password = jwtKeyProperties.getKeystorePassword().toCharArray();
        var keystoreLocation = java.util.Objects.requireNonNull(
                jwtKeyProperties.getKeystoreLocation(),
                "eagle.jwt.keystore-location must not be null");
        if (environment.acceptsProfiles(Profiles.of("prod")) && keystoreLocation instanceof ClassPathResource) {
            throw new IllegalStateException(
                    "生产环境禁止使用 classpath 内置 JWT 密钥库，请通过 EAGLE_JWT_KEYSTORE_LOCATION 挂载外部 file: 密钥文件");
        }
        try (InputStream is = keystoreLocation.getInputStream()) {
            keyStore.load(is, password);
        }
        JWKSet jwkSet = JwtKeySetLoader.loadAll(keyStore, password, jwtKeyProperties);
        log.info("JWT 签名密钥加载完成，active alias={}, total keys={}",
                jwtKeyProperties.getKeyAlias(), jwkSet.size());
        return new ImmutableJWKSet<>(jwkSet);
    }

    @Bean
    public AuthorizationServerSettings authorizationServerSettings(OAuthServerProperties properties) {
        log.info("OAuth2 Authorization Server issuer locked to: {}", properties.getIssuer());
        return AuthorizationServerSettings.builder().issuer(properties.getIssuer()).build();
    }

    /**
     * 为内部服务 access token 绑定受众和机器身份，为用户令牌写入用户信息、角色及租户标识。
     *
     * @param userDetailsService UserDetailsService
     * @return OAuth2TokenCustomizer
     */
    @Bean
    public OAuth2TokenCustomizer<JwtEncodingContext> jwtTokenCustomizer(
            UserDetailsService userDetailsService) {
        return context -> {
            OAuth2TokenType tokenType = context.getTokenType();
            boolean isAccessToken = OAuth2TokenType.ACCESS_TOKEN.equals(tokenType);
            boolean isIdToken = OidcParameterNames.ID_TOKEN.equals(tokenType.getValue());
            if (!isAccessToken && !isIdToken) {
                return;
            }
            String clientId = context.getRegisteredClient().getClientId();
            boolean clientCredentials = AuthorizationGrantType.CLIENT_CREDENTIALS
                    .equals(context.getAuthorizationGrantType());
            MachineClient machine = MachineClient.forClientId(clientId);
            if (machine != null) {
                if (!isAccessToken || !clientCredentials || !clientId.equals(context.getRegisteredClient().getId())) {
                    throw new OAuth2AuthenticationException(OAuth2ErrorCodes.UNAUTHORIZED_CLIENT);
                }
                if (!machine.getScopes().containsAll(context.getAuthorizedScopes())) {
                    throw new OAuth2AuthenticationException(OAuth2ErrorCodes.INVALID_SCOPE);
                }
                context.getClaims().audience(Collections.singletonList(machine.getAudience()))
                        .subject(clientId)
                        .claim(SecurityConstants.TOKEN_USE, SecurityConstants.SERVICE_TOKEN)
                        .claim(SecurityConstants.DETAILS_USERNAME, clientId);
                return;
            }
            if (MachineClient.containsReservedScope(context.getAuthorizedScopes())) {
                throw new OAuth2AuthenticationException(OAuth2ErrorCodes.INVALID_SCOPE);
            }
            if (clientCredentials) {
                context.getClaims().claim(SecurityConstants.DETAILS_USERNAME, clientId);
                return;
            }
            Authentication principal = context.getPrincipal();
            if (principal == null) {
                return;
            }

            EagleUser user = resolveUserForToken(userDetailsService, context, principal.getName());
            // 刷新与切租不会重新走密码登录，签发前必须再次核对账号状态。
            if (!user.isEnabled() || !user.isAccountNonLocked()
                    || !user.isAccountNonExpired() || !user.isCredentialsNonExpired()) {
                throw new OAuth2AuthenticationException(OAuth2ErrorCodes.INVALID_GRANT);
            }
            var claims = context.getClaims()
                    .claim(DETAILS_ROLES, user.getAuthorities().stream()
                            .map(GrantedAuthority::getAuthority)
                            .filter(Objects::nonNull)
                            .map(a -> a.startsWith(SecurityConstants.ROLE_START)
                                    ? a.substring(SecurityConstants.ROLE_START.length()) : a)
                            .collect(Collectors.toList()))
                    .claim(SecurityConstants.DETAILS_USERNAME, user.getUsername())
                    .claim(SecurityConstants.DETAILS_USER_NAME, Objects.requireNonNullElse(user.getName(), ""))
                    .claim(SecurityConstants.DETAILS_PHONE, Objects.requireNonNullElse(user.getPhone(), ""))
                    .claim(SecurityConstants.DETAILS_AVATAR, Objects.requireNonNullElse(user.getAvatar(), ""));
            if (user.getId() != null) {
                claims.claim(SecurityConstants.DETAILS_USER_ID, user.getId());
            }
            if (TenantRuntime.isEnabled() && user.getTenantId() != null) {
                claims.claim(SecurityConstants.DETAILS_TENANT_ID, user.getTenantId());
            }
        };
    }

    private EagleUser resolveUserForToken(
            UserDetailsService userDetailsService,
            JwtEncodingContext context,
            String username) {
        try {
            if (!TenantRuntime.isEnabled()) {
                return (EagleUser) userDetailsService.loadUserByUsername(username);
            }
            String targetTenantId = resolveRequestedTenantId(context);
            if (userDetailsService instanceof EagleUserDetailsServiceImpl eagleUserDetailsService) {
                return eagleUserDetailsService.loadUserByUsernameAndTenant(username, targetTenantId);
            }
            return (EagleUser) userDetailsService.loadUserByUsername(username);
        } catch (ForbiddenException | NotFoundException | DomainException ex) {
            throw new OAuth2AuthenticationException(
                    new OAuth2Error(OAuth2ErrorCodes.ACCESS_DENIED, ex.getMessage(), null), ex);
        } catch (ServiceException ex) {
            String oauthCode = (ex.getErrorCode() == AuthErrorCode.IDENTITY_BLACKLISTED
                    || ex.getErrorCode() == AuthErrorCode.IP_BLACKLISTED)
                    ? OAuth2ErrorCodes.ACCESS_DENIED
                    : OAuth2ErrorCodes.TEMPORARILY_UNAVAILABLE;
            throw new OAuth2AuthenticationException(new OAuth2Error(oauthCode, ex.getMessage(), null), ex);
        }
    }

    private static @Nullable String resolveRequestedTenantId(JwtEncodingContext context) {
        if (AuthorizationGrantType.REFRESH_TOKEN.equals(context.getAuthorizationGrantType())) {
            OAuth2Authorization previousAuth = context.getAuthorization();
            if (previousAuth != null) {
                OAuth2Authorization.Token<OAuth2AccessToken> previousAccessToken = previousAuth.getAccessToken();
                Map<String, Object> prevClaims = previousAccessToken != null ? previousAccessToken.getClaims() : null;
                if (prevClaims != null
                        && prevClaims.get(SecurityConstants.DETAILS_TENANT_ID) instanceof String previousTenantId
                        && !previousTenantId.isBlank()) {
                    return previousTenantId;
                }
            }
            return null;
        }
        String current = TenantContextHolder.getTenantId();
        return current != null && !current.isBlank() ? current : null;
    }
}
