package com.eagle.resource.server.config;

import com.eagle.common.constant.SecurityConstants;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;

import java.time.Instant;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@DisplayName("内部服务安全过滤链")
class InternalServiceSecurityTest {

    private static final String ISSUER = "https://issuer.example";
    private static final String AUDIENCE = "receiver";
    private static final String CLIENT_ID = "caller";
    private static final String FIXTURE_CREDENTIAL = "test-credential";

    private final JwtDecoder baseDecoder = mock(JwtDecoder.class);
    private final WebApplicationContextRunner runner = new WebApplicationContextRunner()
            .withUserConfiguration(TestSecurityConfiguration.class)
            .withBean(JwtDecoder.class, () -> baseDecoder);

    @Test
    @DisplayName("符合服务声明且 scope 正确时放行，并且匹配范围仅包含内部路径")
    void shouldPermitInternalRequestWhenServiceClaimsAndScopeMatch() {
        when(baseDecoder.decode(FIXTURE_CREDENTIAL)).thenReturn(serviceJwt().build());

        runner.run(context -> {
            var security = context.getBean(SecurityFilterChain.class);
            assertThat(security.matches(new MockHttpServletRequest("POST", "/internal/report"))).isTrue();
            assertThat(security.matches(new MockHttpServletRequest("POST", "/report"))).isFalse();
            var request = requestWithCredential();
            var response = exchange(context.getBean(FilterChainProxy.class), request);
            assertThat(response.getStatus()).isEqualTo(204);
            assertThat(request.getSession(false)).isNull();
        });
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidClaims")
    @DisplayName("服务声明不符合接收方契约时返回 Bearer 401")
    void shouldRejectServiceAuthenticationWhenClaimIsInvalid(String scenario, Consumer<Jwt.Builder> change) {
        Jwt.Builder builder = serviceJwt();
        change.accept(builder);
        when(baseDecoder.decode(FIXTURE_CREDENTIAL)).thenReturn(builder.build());

        runner.run(context -> assertBearerChallenge(exchange(
                context.getBean(FilterChainProxy.class), requestWithCredential())));
    }

    @Test
    @DisplayName("服务身份验证通过但缺少当前操作 scope 时返回 403")
    void shouldRejectOperationWhenScopeIsMissing() {
        when(baseDecoder.decode(FIXTURE_CREDENTIAL)).thenReturn(serviceJwt().claim("scope", "reports.read").build());

        runner.run(context -> assertThat(exchange(context.getBean(FilterChainProxy.class), requestWithCredential())
                .getStatus()).isEqualTo(403));
    }

    @Test
    @DisplayName("基础解码器拒绝凭证时返回 Bearer 401")
    void shouldReturnBearerChallengeWhenBaseDecoderRejectsCredential() {
        when(baseDecoder.decode(FIXTURE_CREDENTIAL)).thenThrow(new BadJwtException("fixture rejected"));

        runner.run(context -> assertBearerChallenge(exchange(
                context.getBean(FilterChainProxy.class), requestWithCredential())));
    }

    @Test
    @DisplayName("只有登录会话时仍要求内部服务凭证")
    void shouldRequireServiceCredentialWhenOnlyBrowserSessionExists() {
        var request = new MockHttpServletRequest("POST", "/internal/report");
        var login = new TestingAuthenticationToken("alice", null, "SCOPE_reports.write");
        request.getSession().setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,
                new SecurityContextImpl(login));

        runner.run(context -> assertBearerChallenge(exchange(context.getBean(FilterChainProxy.class), request)));

        verifyNoInteractions(baseDecoder);
    }

    private static Stream<Arguments> invalidClaims() {
        return Stream.of(
                claims("签发方不匹配", jwt -> jwt.issuer("https://other-issuer.example")),
                claims("过期时间缺失", jwt -> jwt.claims(map -> map.remove("exp"))),
                claims("凭证已过期", jwt -> jwt.expiresAt(Instant.EPOCH)),
                claims("缺少目标受众", jwt -> jwt.claims(map -> map.remove("aud"))),
                claims("目标受众不匹配", jwt -> jwt.audience(List.of("another-receiver"))),
                claims("调用方不匹配", jwt -> jwt.subject("another-caller")),
                claims("凭证类型不匹配", jwt -> jwt.claim(SecurityConstants.TOKEN_USE, "user"))
        );
    }

    private static Arguments claims(String description, Consumer<Jwt.Builder> change) {
        return Arguments.of(description, change);
    }

    private static Jwt.Builder serviceJwt() {
        return Jwt.withTokenValue(FIXTURE_CREDENTIAL)
                .header("alg", "RS256")
                .issuer(ISSUER)
                .audience(List.of("additional-audience", AUDIENCE))
                .subject(CLIENT_ID)
                .expiresAt(Instant.parse("2099-01-01T00:00:00Z"))
                .claim(SecurityConstants.TOKEN_USE, SecurityConstants.SERVICE_TOKEN)
                .claim("scope", "reports.write");
    }

    private static MockHttpServletRequest requestWithCredential() {
        var request = new MockHttpServletRequest("POST", "/internal/report");
        request.addHeader("Authorization", "Bearer " + FIXTURE_CREDENTIAL);
        return request;
    }

    private static MockHttpServletResponse exchange(FilterChainProxy chain, MockHttpServletRequest request)
            throws Exception {
        var response = new MockHttpServletResponse();
        chain.doFilter(request, response, (req, res) -> response.setStatus(204));
        return response;
    }

    private static void assertBearerChallenge(MockHttpServletResponse response) {
        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getHeader("WWW-Authenticate")).startsWith("Bearer");
        assertThat(response.getRedirectedUrl()).isNull();
    }

    @Configuration(proxyBeanMethods = false)
    @EnableWebSecurity
    static class TestSecurityConfiguration {

        @Bean
        SecurityFilterChain internalFilterChain(HttpSecurity http, JwtDecoder decoder) throws Exception {
            return InternalServiceSecurity.configure(http, decoder, ISSUER, AUDIENCE, CLIENT_ID)
                    .authorizeHttpRequests(authorize -> authorize.anyRequest().hasAuthority("SCOPE_reports.write"))
                    .build();
        }
    }
}
