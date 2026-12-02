package com.eagle.http.client.config;

import com.eagle.common.http.HttpClientProperties;
import com.eagle.http.client.interceptor.PropagatingHeadersClientHttpRequestInterceptor;
import com.eagle.http.client.support.EagleOAuth2RestServiceClientFactory;
import com.eagle.http.client.support.EagleRestServiceClientFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.client.InMemoryOAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.endpoint.RestClientClientCredentialsTokenResponseClient;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.OAuth2AuthorizationException;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.service.annotation.GetExchange;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.headerDoesNotExist;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class EagleOAuth2RestClientTest {

    private static final String REGISTRATION = "auth-to-system";
    private static final String TOKEN_URI = "https://issuer.example/oauth2/token";
    private static final String RESOURCE_URI = "http://system/internal/query";

    private MockRestServiceServer resourceServer;
    private MockRestServiceServer tokenServer;
    private QueryClient machine;
    private QueryClient ordinary;

    @BeforeEach
    void setUp() {
        var tokenBuilder = EagleOAuth2RestClientAutoConfiguration.tokenEndpointClientBuilder(new HttpClientProperties());
        tokenServer = MockRestServiceServer.bindTo(tokenBuilder).build();
        var tokens = new RestClientClientCredentialsTokenResponseClient();
        tokens.setRestClient(tokenBuilder.build());

        var builder = RestClient.builder().requestInterceptor(new PropagatingHeadersClientHttpRequestInterceptor());
        resourceServer = MockRestServiceServer.bindTo(builder).build();
        var proxies = new EagleRestServiceClientFactory(builder, builder, null);
        var registration = ClientRegistration.withRegistrationId(REGISTRATION)
                .clientId("auth").clientSecret("fixture").scope("system.read")
                .authorizationGrantType(AuthorizationGrantType.CLIENT_CREDENTIALS).tokenUri(TOKEN_URI).build();
        var registrations = new InMemoryClientRegistrationRepository(registration);
        var clients = new InMemoryOAuth2AuthorizedClientService(registrations);
        var factory = new EagleOAuth2RestServiceClientFactory(proxies, registrations, clients, tokens);
        machine = factory.createLoadBalancedClient(QueryClient.class, "system", REGISTRATION);
        ordinary = proxies.createLoadBalancedClient(QueryClient.class, "another-service");
    }

    @AfterEach
    void clearContext() {
        RequestContextHolder.resetRequestAttributes();
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("用户请求与后台调用复用服务令牌，普通代理保留原有请求头行为")
    void shouldReuseMachineTokenAcrossServletAndBackgroundCallsAndIsolateOrdinaryClient() {
        expectToken("machine-token", 600);
        resourceServer.expect(requestTo(RESOURCE_URI))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer machine-token"))
                .andExpect(header("X-Request-Id", "trace-1")).andRespond(withSuccess());
        resourceServer.expect(requestTo(RESOURCE_URI))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer machine-token"))
                .andExpect(headerDoesNotExist("X-Request-Id")).andRespond(withSuccess());
        resourceServer.expect(requestTo("http://another-service/internal/query"))
                .andExpect(headerDoesNotExist(HttpHeaders.AUTHORIZATION)).andRespond(withSuccess());
        resourceServer.expect(requestTo("http://another-service/internal/query"))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer user-2")).andRespond(withSuccess());

        simulateUser("user-1");
        machine.query();
        clearContext();
        machine.query();
        ordinary.query();
        simulateUser("user-2");
        ordinary.query();

        tokenServer.verify();
        resourceServer.verify();
    }

    @Test
    @DisplayName("令牌即将过期时应重新申请")
    void shouldObtainNewTokenWhenCachedTokenNearsExpiry() {
        expectToken("expiring", 1);
        expectToken("renewed", 600);
        resourceServer.expect(requestTo(RESOURCE_URI))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer expiring")).andRespond(withSuccess());
        resourceServer.expect(requestTo(RESOURCE_URI))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer renewed")).andRespond(withSuccess());

        machine.query();
        machine.query();

        tokenServer.verify();
        resourceServer.verify();
    }

    @Test
    @DisplayName("资源服务器拒绝令牌时应淘汰缓存并在下次调用重新申请")
    void shouldEvictCachedTokenWhenResourceServerReturnsInvalidToken() {
        expectToken("revoked", 600);
        expectToken("replacement", 600);
        resourceServer.expect(requestTo(RESOURCE_URI))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer revoked"))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED)
                        .header(HttpHeaders.WWW_AUTHENTICATE, "Bearer error=\"invalid_token\""));
        resourceServer.expect(requestTo(RESOURCE_URI))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer replacement")).andRespond(withSuccess());

        assertThatThrownBy(machine::query).isInstanceOf(HttpClientErrorException.Unauthorized.class);
        machine.query();

        tokenServer.verify();
        resourceServer.verify();
    }

    @Test
    @DisplayName("申请令牌失败时应中止下游调用")
    void shouldAbortRequestWhenTokenEndpointRejectsClient() {
        simulateUser("user-1");
        tokenServer.expect(requestTo(TOKEN_URI)).andRespond(withStatus(HttpStatus.UNAUTHORIZED)
                .contentType(MediaType.APPLICATION_JSON).body("{\"error\":\"invalid_client\"}"));

        assertThatThrownBy(machine::query).isInstanceOf(OAuth2AuthorizationException.class);

        tokenServer.verify();
        resourceServer.verify();
    }

    private void expectToken(String token, int expiresIn) {
        tokenServer.expect(requestTo(TOKEN_URI))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Basic YXV0aDpmaXh0dXJl"))
                .andExpect(headerDoesNotExist("X-Request-Id"))
                .andExpect(content().string("grant_type=client_credentials&scope=system.read"))
                .andRespond(withSuccess("""
                        {"access_token":"%s","token_type":"Bearer","expires_in":%d}
                        """.formatted(token, expiresIn), MediaType.APPLICATION_JSON));
    }

    private static void simulateUser(String name) {
        var inbound = new MockHttpServletRequest();
        inbound.addHeader(HttpHeaders.AUTHORIZATION, "Bearer " + name);
        inbound.addHeader("X-Request-Id", "trace-1");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(inbound));
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.unauthenticated(name, null));
    }

    interface QueryClient {
        @GetExchange("/internal/query")
        void query();
    }
}
