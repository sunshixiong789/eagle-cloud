package com.eagle.auth.core.infrastructure.security;

import com.eagle.auth.core.application.support.BlacklistChecker;
import com.eagle.auth.core.domain.AuthErrorCode;
import com.eagle.auth.core.domain.model.Account;
import com.eagle.auth.core.domain.model.enums.AccountStatus;
import com.eagle.auth.core.domain.repository.AccountRepository;
import com.eagle.auth.core.infrastructure.adapter.EagleUserDetailsServiceImpl;
import com.eagle.common.constant.SecurityConstants;
import com.eagle.common.dto.EagleUser;
import com.eagle.common.exception.DomainException;
import com.eagle.common.exception.ForbiddenException;
import com.eagle.common.exception.NotFoundException;
import com.eagle.common.exception.ServiceException;
import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.common.tenant.TenantRuntime;
import com.eagle.resource.server.config.EagleJwtAuthenticationConverter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClaimAccessor;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.OAuth2RefreshToken;
import org.springframework.security.oauth2.core.OAuth2Token;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AccessTokenAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2ClientAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.context.AuthorizationServerContextHolder;
import org.springframework.security.oauth2.server.authorization.token.DefaultOAuth2TokenContext;
import org.springframework.security.oauth2.server.authorization.token.OAuth2TokenContext;
import org.springframework.security.oauth2.server.authorization.token.OAuth2TokenGenerator;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.security.Principal;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * {@code grant_type=tenant_switch} 认证提供者。
 *
 * <p>校验用户身份令牌（拒绝机器令牌及吊销/失效令牌）、账号状态与黑名单、目标租户可用性与成员资格后，
 * 签发绑定目标租户的新 Access / Refresh / OIDC ID Token，不额外记入登录成功审计与 IP 解封逻辑。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TenantSwitchAuthenticationProvider implements AuthenticationProvider {

    private final TenantSelectionStore selections;
    private final BlacklistAwareJwtDecoder jwtDecoder;
    private final AccountRepository accountRepository;
    private final BlacklistChecker blacklistChecker;
    private final EagleUserDetailsServiceImpl userDetailsService;
    private final OAuth2AuthorizationService authorizationService;
    private final OAuth2TokenGenerator<? extends OAuth2Token> tokenGenerator;

    @Override
    public Authentication authenticate(Authentication authentication) throws AuthenticationException {
        TenantSwitchAuthenticationToken switchAuth = (TenantSwitchAuthenticationToken) authentication;
        if (!TenantRuntime.isEnabled()) {
            throw new OAuth2AuthenticationException(new OAuth2Error(
                    OAuth2ErrorCodes.UNSUPPORTED_GRANT_TYPE,
                    AuthErrorCode.TENANT_SWITCH_DISABLED.getDefaultMessage(),
                    null));
        }

        OAuth2ClientAuthenticationToken clientPrincipal = requireAuthenticatedClient(switchAuth);
        RegisteredClient registeredClient = clientPrincipal.getRegisteredClient();
        if (registeredClient == null
                || !registeredClient.getAuthorizationGrantTypes().contains(TenantSwitchAuthenticationToken.TENANT_SWITCH)) {
            throw new OAuth2AuthenticationException(new OAuth2Error(OAuth2ErrorCodes.UNAUTHORIZED_CLIENT));
        }

        long selectionOrder = selections.begin();
        Jwt jwt = decodeUserJwt(switchAuth.getSubjectToken());
        String username = resolveUsername(jwt);
        Account account = accountRepository.findByUsername(username)
                .orElseThrow(() -> new OAuth2AuthenticationException(new OAuth2Error(
                        OAuth2ErrorCodes.ACCESS_DENIED,
                        AuthErrorCode.ACCOUNT_NOT_FOUND.getDefaultMessage(),
                        null)));
        if (account.getStatus() == AccountStatus.FROZEN) {
            throw new OAuth2AuthenticationException(new OAuth2Error(
                    "account_frozen",
                    AuthErrorCode.ACCOUNT_FROZEN.getDefaultMessage(),
                    null));
        }
        try {
            blacklistChecker.checkAccount(account.getId());
        } catch (ServiceException | ForbiddenException ex) {
            throw new OAuth2AuthenticationException(new OAuth2Error(
                    OAuth2ErrorCodes.ACCESS_DENIED, ex.getMessage(), null), ex);
        }

        String targetTenantId = switchAuth.getTargetTenantId();
        EagleUser eagleUser = loadTargetTenantUser(username, targetTenantId);
        Set<String> authorizedScopes = resolveAuthorizedScopes(registeredClient, switchAuth.getScopes());

        return TenantContextHolder.runAsTenant(targetTenantId, () ->
                generateTokens(eagleUser, registeredClient, clientPrincipal, authorizedScopes, selectionOrder));
    }

    @Override
    public boolean supports(Class<?> authentication) {
        return TenantSwitchAuthenticationToken.class.isAssignableFrom(authentication);
    }

    private Jwt decodeUserJwt(String subjectToken) {
        try {
            Jwt jwt = jwtDecoder.decode(subjectToken);
            return EagleJwtAuthenticationConverter.requireUserToken(jwt);
        } catch (JwtException | AuthenticationException ex) {
            throw new OAuth2AuthenticationException(new OAuth2Error(
                    OAuth2ErrorCodes.INVALID_GRANT, ex.getMessage(), null), ex);
        }
    }

    private static String resolveUsername(Jwt jwt) {
        String username = jwt.getClaimAsString(SecurityConstants.DETAILS_USERNAME);
        if (!StringUtils.hasText(username)) {
            username = jwt.getSubject();
        }
        if (!StringUtils.hasText(username)) {
            throw new OAuth2AuthenticationException(new OAuth2Error(
                    OAuth2ErrorCodes.INVALID_GRANT, "Subject token missing username", null));
        }
        return username;
    }

    private EagleUser loadTargetTenantUser(String username, String targetTenantId) {
        EagleUser eagleUser;
        try {
            eagleUser = userDetailsService.loadUserByUsernameAndTenant(username, targetTenantId);
        } catch (ForbiddenException | NotFoundException | DomainException | ServiceException ex) {
            throw new OAuth2AuthenticationException(new OAuth2Error(
                    OAuth2ErrorCodes.ACCESS_DENIED,
                    AuthErrorCode.TENANT_SWITCH_ACCESS_DENIED.getDefaultMessage(),
                    null), ex);
        }
        if (!targetTenantId.equals(eagleUser.getTenantId())) {
            throw new OAuth2AuthenticationException(new OAuth2Error(
                    OAuth2ErrorCodes.ACCESS_DENIED,
                    AuthErrorCode.TENANT_SWITCH_ACCESS_DENIED.getDefaultMessage(),
                    null));
        }
        return eagleUser;
    }

    private static Set<String> resolveAuthorizedScopes(RegisteredClient client, Set<String> requestedScopes) {
        if (requestedScopes.isEmpty()) {
            return client.getScopes();
        }
        if (!client.getScopes().containsAll(requestedScopes)) {
            throw new OAuth2AuthenticationException(OAuth2ErrorCodes.INVALID_SCOPE);
        }
        return Collections.unmodifiableSet(new LinkedHashSet<>(requestedScopes));
    }

    private OAuth2ClientAuthenticationToken requireAuthenticatedClient(Authentication authentication) {
        if (authentication.getPrincipal() instanceof OAuth2ClientAuthenticationToken token
                && token.isAuthenticated()) {
            return token;
        }
        throw new OAuth2AuthenticationException(OAuth2ErrorCodes.INVALID_CLIENT);
    }

    private OAuth2AccessTokenAuthenticationToken generateTokens(
            EagleUser eagleUser,
            RegisteredClient registeredClient,
            OAuth2ClientAuthenticationToken clientPrincipal,
            Set<String> authorizedScopes, long selectionOrder) {
        UsernamePasswordAuthenticationToken userAuthentication =
                new UsernamePasswordAuthenticationToken(
                        eagleUser.getUsername(), null, eagleUser.getAuthorities());

        DefaultOAuth2TokenContext.Builder ctxBuilder = DefaultOAuth2TokenContext.builder()
                .registeredClient(registeredClient)
                .principal(userAuthentication)
                .authorizationServerContext(AuthorizationServerContextHolder.getContext())
                .authorizationGrantType(TenantSwitchAuthenticationToken.TENANT_SWITCH)
                .authorizedScopes(authorizedScopes);

        OAuth2Token generatedAccess = tokenGenerator.generate(
                ctxBuilder.tokenType(OAuth2TokenType.ACCESS_TOKEN).build());
        if (generatedAccess == null) {
            throw new OAuth2AuthenticationException(new OAuth2Error(
                    "server_error", "Failed to generate access token", null));
        }
        OAuth2AccessToken accessToken = new OAuth2AccessToken(
                OAuth2AccessToken.TokenType.BEARER,
                generatedAccess.getTokenValue(),
                generatedAccess.getIssuedAt(),
                generatedAccess.getExpiresAt(),
                authorizedScopes);

        OAuth2RefreshToken refreshToken = null;
        if (registeredClient.getAuthorizationGrantTypes().contains(AuthorizationGrantType.REFRESH_TOKEN)) {
            OAuth2TokenContext refreshCtx = ctxBuilder
                    .tokenType(OAuth2TokenType.REFRESH_TOKEN).build();
            OAuth2Token generatedRefresh = tokenGenerator.generate(refreshCtx);
            if (generatedRefresh != null) {
                refreshToken = (OAuth2RefreshToken) generatedRefresh;
            }
        }

        OAuth2Authorization.Builder authzBuilder = OAuth2Authorization
                .withRegisteredClient(registeredClient)
                .principalName(eagleUser.getUsername())
                .attribute(TenantSelectionStore.ORDER, selectionOrder)
                .authorizationGrantType(TenantSwitchAuthenticationToken.TENANT_SWITCH)
                .authorizedScopes(authorizedScopes)
                .attribute(Principal.class.getName(), userAuthentication);

        if (generatedAccess instanceof ClaimAccessor claimAccessor) {
            authzBuilder.token(accessToken, md ->
                    md.put(OAuth2Authorization.Token.CLAIMS_METADATA_NAME, claimAccessor.getClaims()));
        } else {
            authzBuilder.accessToken(accessToken);
        }
        if (refreshToken != null) {
            authzBuilder.refreshToken(refreshToken);
        }

        OidcIdTokenIssuer.issueIfOpenid(
                authzBuilder,
                registeredClient,
                userAuthentication,
                TenantSwitchAuthenticationToken.TENANT_SWITCH,
                tokenGenerator);

        OAuth2Authorization authorization = authzBuilder.build();
        authorizationService.save(authorization);

        log.info("tenant switched: accountId={}, username={}, targetTenantId={}",
                eagleUser.getId(), eagleUser.getUsername(), eagleUser.getTenantId());

        return new OAuth2AccessTokenAuthenticationToken(
                registeredClient, clientPrincipal, accessToken, refreshToken,
                Collections.emptyMap());
    }
}
