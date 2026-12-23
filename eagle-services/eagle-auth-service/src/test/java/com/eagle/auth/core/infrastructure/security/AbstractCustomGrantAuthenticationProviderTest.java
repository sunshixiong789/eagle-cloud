package com.eagle.auth.core.infrastructure.security;

import com.eagle.auth.core.domain.AuthErrorCode;
import com.eagle.auth.core.domain.model.Account;
import com.eagle.auth.core.domain.model.enums.FreezeReason;
import com.eagle.common.exception.codes.CommonErrorCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.OAuth2Token;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2ClientAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.token.OAuth2TokenGenerator;

import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("AbstractCustomGrantAuthenticationProvider 异常翻译与状态守卫")
class AbstractCustomGrantAuthenticationProviderTest {

    private static final AuthorizationGrantType SAMPLE_GRANT = new AuthorizationGrantType("urn:test:custom");

    @Mock
    private OAuth2AuthorizationService authorizationService;
    @Mock
    private OAuth2TokenGenerator<? extends OAuth2Token> tokenGenerator;
    @Mock
    private UserDetailsService userDetailsService;

    private OAuth2ClientAuthenticationToken authenticatedClient(boolean supportsGrant) {
        RegisteredClient.Builder builder = RegisteredClient.withId("cid")
                .clientId("app")
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .redirectUri("https://example.invalid/cb");
        if (supportsGrant) {
            builder.authorizationGrantType(SAMPLE_GRANT);
        }
        OAuth2ClientAuthenticationToken token = mock(OAuth2ClientAuthenticationToken.class);
        when(token.isAuthenticated()).thenReturn(true);
        when(token.getRegisteredClient()).thenReturn(builder.build());
        return token;
    }

    private AbstractCustomGrantAuthenticationProvider provider(Function<Authentication, Account> handler) {
        return new AbstractCustomGrantAuthenticationProvider(authorizationService, tokenGenerator, userDetailsService) {
            @Override
            protected AuthorizationGrantType grantType() {
                return SAMPLE_GRANT;
            }

            @Override
            protected Class<? extends Authentication> authenticationTokenClass() {
                return TestingAuthenticationToken.class;
            }

            @Override
            protected Account authenticateGrant(Authentication authentication) {
                return handler.apply(authentication);
            }
        };
    }

    @Test
    @DisplayName("ServiceException 按黑名单与服务不可用映射为 access_denied / temporarily_unavailable")
    void shouldTranslateServiceExceptionsToOAuth2Errors() {
        Authentication auth = new TestingAuthenticationToken(authenticatedClient(true), "cred");

        assertThatThrownBy(() -> provider(a -> {
            throw AuthErrorCode.IDENTITY_BLACKLISTED.toServiceException();
        }).authenticate(auth))
                .isInstanceOfSatisfying(OAuth2AuthenticationException.class,
                        ex -> assertThat(ex.getError().getErrorCode()).isEqualTo(OAuth2ErrorCodes.ACCESS_DENIED));

        assertThatThrownBy(() -> provider(a -> {
            throw AuthErrorCode.IP_BLACKLISTED.toServiceException();
        }).authenticate(auth))
                .isInstanceOfSatisfying(OAuth2AuthenticationException.class,
                        ex -> assertThat(ex.getError().getErrorCode()).isEqualTo(OAuth2ErrorCodes.ACCESS_DENIED));

        assertThatThrownBy(() -> provider(a -> {
            throw CommonErrorCode.SERVICE_UNAVAILABLE.toServiceException();
        }).authenticate(auth))
                .isInstanceOfSatisfying(OAuth2AuthenticationException.class,
                        ex -> assertThat(ex.getError().getErrorCode())
                                .isEqualTo(OAuth2ErrorCodes.TEMPORARILY_UNAVAILABLE));
    }

    @Test
    @DisplayName("Domain/Forbidden/NotFound 映射为 access_denied，冻结账号映射为 account_frozen")
    void shouldTranslateBusinessExceptionsAndFrozenAccount() {
        Authentication auth = new TestingAuthenticationToken(authenticatedClient(true), "cred");

        assertThatThrownBy(() -> provider(a -> {
            throw AuthErrorCode.SMS_CODE_INVALID.toDomainException();
        }).authenticate(auth))
                .isInstanceOfSatisfying(OAuth2AuthenticationException.class,
                        ex -> assertThat(ex.getError().getErrorCode()).isEqualTo(OAuth2ErrorCodes.ACCESS_DENIED));

        Account frozen = Account.create("bob", "{noop}pw", null, null);
        frozen.freezeByAdmin(1L, "admin", FreezeReason.OTHER, null, "test");
        assertThatThrownBy(() -> provider(a -> frozen).authenticate(auth))
                .isInstanceOfSatisfying(OAuth2AuthenticationException.class,
                        ex -> assertThat(ex.getError().getErrorCode()).isEqualTo("account_frozen"));
    }

    @Test
    @DisplayName("未认证客户端或未授权 grant_type 应拒绝")
    void shouldRejectUnauthenticatedOrUnauthorizedClient() {
        var unauthenticated = new TestingAuthenticationToken("anonymous", "cred");
        assertThatThrownBy(() -> provider(a -> null).authenticate(unauthenticated))
                .isInstanceOfSatisfying(OAuth2AuthenticationException.class,
                        ex -> assertThat(ex.getError().getErrorCode()).isEqualTo("invalid_client"));

        var unauthorized = new TestingAuthenticationToken(authenticatedClient(false), "cred");
        assertThatThrownBy(() -> provider(a -> null).authenticate(unauthorized))
                .isInstanceOfSatisfying(OAuth2AuthenticationException.class,
                        ex -> assertThat(ex.getError().getErrorCode()).isEqualTo("unauthorized_client"));
    }
}
