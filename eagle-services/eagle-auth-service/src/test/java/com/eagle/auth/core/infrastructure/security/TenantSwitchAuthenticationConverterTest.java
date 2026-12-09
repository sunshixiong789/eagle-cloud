package com.eagle.auth.core.infrastructure.security;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2ClientAuthenticationToken;
import org.springframework.security.oauth2.server.authorization.client.InMemoryRegisteredClientRepository;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("TenantSwitchAuthenticationConverter 与 public client 兼容测试")
class TenantSwitchAuthenticationConverterTest {

    private final TenantSwitchAuthenticationConverter converter = new TenantSwitchAuthenticationConverter();
    private final CustomGrantPublicClientAuthenticationConverter publicClientConverter =
            new CustomGrantPublicClientAuthenticationConverter("/oauth2/revoke");

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private static void givenAuthenticatedClient() {
        RegisteredClient client = RegisteredClient.withId("c1")
                .clientId("eagleWeb")
                .clientAuthenticationMethod(ClientAuthenticationMethod.NONE)
                .authorizationGrantType(TenantSwitchAuthenticationToken.TENANT_SWITCH)
                .build();
        SecurityContextHolder.getContext().setAuthentication(
                new OAuth2ClientAuthenticationToken(client, ClientAuthenticationMethod.NONE, null));
    }

    @Test
    @DisplayName("非 tenant_switch 授权类型返回 null")
    void shouldIgnoreOtherGrantTypes() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/oauth2/token");
        request.setParameter(OAuth2ParameterNames.GRANT_TYPE, "sms_code");

        assertThat(converter.convert(request)).isNull();
    }

    @Test
    @DisplayName("优先从 subject_token 参数提取并校验 tenant_id 与 scope")
    void shouldExtractSubjectTokenParamAndTenantId() {
        givenAuthenticatedClient();
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/oauth2/token");
        request.setParameter(OAuth2ParameterNames.GRANT_TYPE, "tenant_switch");
        request.setParameter("tenant_id", "t_acme");
        request.setParameter("subject_token", "jwt-from-param");
        request.setParameter(OAuth2ParameterNames.SCOPE, "openid profile");
        request.addHeader(HttpHeaders.AUTHORIZATION, "Bearer ignored-when-param-present");

        TenantSwitchAuthenticationToken auth = (TenantSwitchAuthenticationToken) converter.convert(request);

        assertThat(auth).isNotNull();
        assertThat(auth.getTargetTenantId()).isEqualTo("t_acme");
        assertThat(auth.getSubjectToken()).isEqualTo("jwt-from-param");
        assertThat(auth.getScopes()).containsExactlyInAnyOrder("openid", "profile");
    }

    @Test
    @DisplayName("未传 subject_token 参数时支持从 Authorization: Bearer 头提取，并忽略 Basic 头")
    void shouldFallbackToBearerHeaderAndIgnoreBasicHeader() {
        givenAuthenticatedClient();
        MockHttpServletRequest bearerRequest = new MockHttpServletRequest("POST", "/oauth2/token");
        bearerRequest.setParameter(OAuth2ParameterNames.GRANT_TYPE, "tenant_switch");
        bearerRequest.setParameter("tenant_id", "t_acme");
        bearerRequest.addHeader(HttpHeaders.AUTHORIZATION, "Bearer jwt-from-header");

        TenantSwitchAuthenticationToken auth = (TenantSwitchAuthenticationToken) converter.convert(bearerRequest);
        assertThat(auth).isNotNull();
        assertThat(auth.getSubjectToken()).isEqualTo("jwt-from-header");

        MockHttpServletRequest basicOnlyRequest = new MockHttpServletRequest("POST", "/oauth2/token");
        basicOnlyRequest.setParameter(OAuth2ParameterNames.GRANT_TYPE, "tenant_switch");
        basicOnlyRequest.setParameter("tenant_id", "t_acme");
        basicOnlyRequest.addHeader(HttpHeaders.AUTHORIZATION, "Basic dXNlcjpzZWNyZXQ=");

        assertThatThrownBy(() -> converter.convert(basicOnlyRequest))
                .isInstanceOfSatisfying(OAuth2AuthenticationException.class,
                        ex -> assertThat(ex.getError().getErrorCode()).isEqualTo(OAuth2ErrorCodes.INVALID_REQUEST));
    }

    @Test
    @DisplayName("非法或缺失 tenant_id 时拒绝请求")
    void shouldRejectMissingOrInvalidTenantId() {
        givenAuthenticatedClient();
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/oauth2/token");
        request.setParameter(OAuth2ParameterNames.GRANT_TYPE, "tenant_switch");
        request.setParameter("tenant_id", "__ROOT__");
        request.setParameter("subject_token", "jwt");

        assertThatThrownBy(() -> converter.convert(request))
                .isInstanceOfSatisfying(OAuth2AuthenticationException.class,
                        ex -> assertThat(ex.getError().getErrorCode()).isEqualTo(OAuth2ErrorCodes.INVALID_REQUEST));
    }

    @Test
    @DisplayName("CustomGrantPublicClientAuthenticationConverter 携带 Bearer 头放行公共客户端，携带 Basic 头退让保密客户端")
    void shouldHandlePublicVsConfidentialClientOnTenantSwitch() {
        MockHttpServletRequest publicReq = new MockHttpServletRequest("POST", "/oauth2/token");
        publicReq.setParameter(OAuth2ParameterNames.GRANT_TYPE, "tenant_switch");
        publicReq.setParameter(OAuth2ParameterNames.CLIENT_ID, "eagleWeb");
        publicReq.setParameter("tenant_id", "t_acme");
        publicReq.addHeader(HttpHeaders.AUTHORIZATION, "Bearer old-jwt");

        OAuth2ClientAuthenticationToken publicAuth =
                (OAuth2ClientAuthenticationToken) publicClientConverter.convert(publicReq);
        assertThat(publicAuth).isNotNull();
        assertThat(publicAuth.getClientAuthenticationMethod()).isEqualTo(ClientAuthenticationMethod.NONE);
        assertThat(publicAuth.getPrincipal()).isEqualTo("eagleWeb");

        MockHttpServletRequest confidentialReq = new MockHttpServletRequest("POST", "/oauth2/token");
        confidentialReq.setParameter(OAuth2ParameterNames.GRANT_TYPE, "tenant_switch");
        confidentialReq.setParameter(OAuth2ParameterNames.CLIENT_ID, "web");
        confidentialReq.addHeader(HttpHeaders.AUTHORIZATION, "Basic Y2xpZW50OnNlY3JldA==");

        assertThat(publicClientConverter.convert(confidentialReq)).isNull();
    }

    @Test
    @DisplayName("CustomGrantClientAuthenticationProvider 放行 public 客户端 tenant_switch 请求（免 PKCE）")
    void shouldAuthenticatePublicClientWithCustomGrantProviderOnTenantSwitch() {
        RegisteredClient client = RegisteredClient.withId("c1")
                .clientId("eagleWeb")
                .clientAuthenticationMethod(ClientAuthenticationMethod.NONE)
                .authorizationGrantType(TenantSwitchAuthenticationToken.TENANT_SWITCH)
                .build();
        var provider = new CustomGrantClientAuthenticationProvider(new InMemoryRegisteredClientRepository(client));

        MockHttpServletRequest publicReq = new MockHttpServletRequest("POST", "/oauth2/token");
        publicReq.setParameter(OAuth2ParameterNames.GRANT_TYPE, "tenant_switch");
        publicReq.setParameter(OAuth2ParameterNames.CLIENT_ID, "eagleWeb");
        publicReq.setParameter("tenant_id", "t_acme");
        publicReq.setParameter("subject_token", "old-jwt");

        OAuth2ClientAuthenticationToken unauthenticated =
                (OAuth2ClientAuthenticationToken) publicClientConverter.convert(publicReq);
        assertThat(unauthenticated).isNotNull();

        OAuth2ClientAuthenticationToken authenticated =
                (OAuth2ClientAuthenticationToken) provider.authenticate(unauthenticated);
        assertThat(authenticated).isNotNull();
        assertThat(authenticated.isAuthenticated()).isTrue();
        assertThat(authenticated.getRegisteredClient()).isSameAs(client);
    }
}
