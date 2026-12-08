package com.eagle.resource.server.config;

import com.eagle.common.constant.SecurityConstants;
import com.eagle.common.dto.EagleUser;
import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.common.tenant.TenantProperties;
import com.eagle.common.tenant.TenantRuntime;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.security.autoconfigure.SecurityAutoConfiguration;
import org.springframework.boot.security.autoconfigure.web.servlet.ServletWebSecurityAutoConfiguration;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.security.web.SecurityFilterChain;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * {@link TenantContextFilter} 单元测试与安全过滤链集成测试。
 */
@DisplayName("TenantContextFilter")
class TenantContextFilterTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final TenantContextFilter filter = new TenantContextFilter(objectMapper);

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
        TenantRuntime.reset();
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("多租户关闭时直接放行且不写入 TenantContextHolder")
    void shouldPassThroughWithoutTouchingTenantContextWhenDisabled() throws Exception {
        TenantProperties props = new TenantProperties();
        props.setEnabled(false);
        TenantRuntime.configureForTest(props);

        setEagleAuth("user1", "t1", "ROLE_user");
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/demo");
        request.addHeader("X-Tenant-Id", "t2");
        MockHttpServletResponse response = new MockHttpServletResponse();

        AtomicReference<String> observedInChain = new AtomicReference<>("UNSET");
        filter.doFilter(request, response, (req, res) -> observedInChain.set(TenantContextHolder.getTenantId()));

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(observedInChain.get()).isNull();
        assertThat(TenantContextHolder.getTenantId()).isNull();
    }

    @Test
    @DisplayName("多租户开启且无请求头时使用 JWT 中的 tenant_id，结束后清空")
    void shouldBindJwtTenantWhenHeaderAbsentAndClearAfterChain() throws Exception {
        enableTenantRuntime(true);
        setEagleAuth("user1", "t1", "ROLE_user");

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/demo");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> observedInChain = new AtomicReference<>();

        filter.doFilter(request, response, (req, res) -> observedInChain.set(TenantContextHolder.getTenantId()));

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(observedInChain.get()).isEqualTo("t1");
        assertThat(TenantContextHolder.getTenantId()).isNull();
    }

    @Test
    @DisplayName("普通用户携带不匹配的 X-Tenant-Id 请求头时返回 403 与 17002")
    void shouldRejectMismatchedHeaderForRegularUserWith403() throws Exception {
        enableTenantRuntime(true);
        setEagleAuth("user1", "t1", "ROLE_user");

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/demo");
        request.addHeader("X-Tenant-Id", "t2");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getContentType()).startsWith("application/json");
        JsonNode json = objectMapper.readTree(response.getContentAsString());
        assertThat(json.get("errorCode").asInt()).isEqualTo(17002);
        assertThat(json.get("status").asInt()).isEqualTo(403);
        assertThat(json.get("path").asText()).isEqualTo("/api/demo");
        assertThat(chain.getRequest()).isNull();
        assertThat(TenantContextHolder.getTenantId()).isNull();
    }

    @Test
    @DisplayName("超级管理员在允许覆盖时可凭 X-Tenant-Id 切换租户上下文")
    void shouldAllowSuperAdminHeaderOverrideWhenEnabled() throws Exception {
        enableTenantRuntime(true);
        setEagleAuth("root", "0", "ROLE_super_admin");

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/demo");
        request.addHeader("X-Tenant-Id", "t2");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> observedInChain = new AtomicReference<>();

        filter.doFilter(request, response, (req, res) -> observedInChain.set(TenantContextHolder.getTenantId()));

        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(observedInChain.get()).isEqualTo("t2");
        assertThat(TenantContextHolder.getTenantId()).isNull();
    }

    @Test
    @DisplayName("禁止超级管理员头覆盖时即使 ROLE_super_admin 也返回 403 与 17002")
    void shouldRejectSuperAdminHeaderOverrideWhenDisallowed() throws Exception {
        enableTenantRuntime(false);
        setEagleAuth("root", "0", "ROLE_super_admin");

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/demo");
        request.addHeader("X-Tenant-Id", "t2");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, new MockFilterChain());

        assertThat(response.getStatus()).isEqualTo(403);
        JsonNode json = objectMapper.readTree(response.getContentAsString());
        assertThat(json.get("errorCode").asInt()).isEqualTo(17002);
    }

    @Test
    @DisplayName("请求头租户 ID 格式非法时返回 400 与 17001")
    void shouldRejectInvalidHeaderWith400() throws Exception {
        enableTenantRuntime(true);
        setEagleAuth("user1", "t1", "ROLE_user");

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/demo");
        request.addHeader("X-Tenant-Id", "../x");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(400);
        assertThat(response.getContentType()).startsWith("application/json");
        JsonNode json = objectMapper.readTree(response.getContentAsString());
        assertThat(json.get("errorCode").asInt()).isEqualTo(17001);
        assertThat(chain.getRequest()).isNull();
        assertThat(TenantContextHolder.getTenantId()).isNull();
    }

    @Test
    @DisplayName("服务令牌采纳请求头租户，匿名请求忽略请求头租户")
    void shouldBindHeaderForServiceTokenAndIgnoreForAnonymous() throws Exception {
        enableTenantRuntime(true);

        Jwt serviceJwt = Jwt.withTokenValue("svc-token")
                .header("alg", "RS256")
                .subject("auth-to-system")
                .claim(SecurityConstants.TOKEN_USE, SecurityConstants.SERVICE_TOKEN)
                .build();
        SecurityContextHolder.getContext().setAuthentication(
                new JwtAuthenticationToken(serviceJwt, AuthorityUtils.createAuthorityList("SCOPE_users.sync")));

        MockHttpServletRequest svcRequest = new MockHttpServletRequest("GET", "/internal/users");
        svcRequest.addHeader("X-Tenant-Id", "t2");
        AtomicReference<String> svcTenant = new AtomicReference<>();
        filter.doFilter(svcRequest, new MockHttpServletResponse(),
                (req, res) -> svcTenant.set(TenantContextHolder.getTenantId()));
        assertThat(svcTenant.get()).isEqualTo("t2");
        assertThat(TenantContextHolder.getTenantId()).isNull();

        SecurityContextHolder.getContext().setAuthentication(
                new AnonymousAuthenticationToken("key", "anonymousUser",
                        AuthorityUtils.createAuthorityList("ROLE_ANONYMOUS")));

        MockHttpServletRequest anonRequest = new MockHttpServletRequest("GET", "/public/info");
        anonRequest.addHeader("X-Tenant-Id", "t2");
        AtomicReference<String> anonTenant = new AtomicReference<>("UNSET");
        filter.doFilter(anonRequest, new MockHttpServletResponse(),
                (req, res) -> anonTenant.set(TenantContextHolder.getTenantId()));
        assertThat(anonTenant.get()).isNull();
    }

    @Test
    @DisplayName("外层存在租户上下文时，过滤完成后必须精确恢复外层快照")
    void shouldRestoreOuterTenantContextAfterExecution() throws Exception {
        enableTenantRuntime(true);
        TenantContextHolder.setTenantId("t-outer");
        setEagleAuth("user1", "t1", "ROLE_user");

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/demo");
        AtomicReference<String> innerTenant = new AtomicReference<>();

        filter.doFilter(request, new MockHttpServletResponse(),
                (req, res) -> innerTenant.set(TenantContextHolder.getTenantId()));

        assertThat(innerTenant.get()).isEqualTo("t1");
        assertThat(TenantContextHolder.getTenantId()).isEqualTo("t-outer");
    }

    @Test
    @DisplayName("未绑定租户的用户令牌无请求头时保持租户上下文为空，携带请求头时拒绝 403")
    void shouldHandleUnboundUserToken() throws Exception {
        enableTenantRuntime(true);
        setEagleAuth("unbound-user", null, "ROLE_user");

        MockHttpServletRequest noHeaderReq = new MockHttpServletRequest("GET", "/api/demo");
        AtomicReference<String> observed = new AtomicReference<>("UNSET");
        filter.doFilter(noHeaderReq, new MockHttpServletResponse(),
                (req, res) -> observed.set(TenantContextHolder.getTenantId()));
        assertThat(observed.get()).isNull();

        MockHttpServletRequest withHeaderReq = new MockHttpServletRequest("GET", "/api/demo");
        withHeaderReq.addHeader("X-Tenant-Id", "t2");
        MockHttpServletResponse withHeaderRes = new MockHttpServletResponse();
        filter.doFilter(withHeaderReq, withHeaderRes, new MockFilterChain());
        assertThat(withHeaderRes.getStatus()).isEqualTo(403);
        JsonNode json = objectMapper.readTree(withHeaderRes.getContentAsString());
        assertThat(json.get("errorCode").asInt()).isEqualTo(17002);
    }

    @Test
    @DisplayName("ResourceServerSecurityConfig 与 InternalServiceSecurity 均在 BearerTokenAuthenticationFilter 后挂载 TenantContextFilter")
    void shouldWireTenantContextFilterInUserAndInternalSecurityChains() {
        enableTenantRuntime(true);
        JwtDecoder decoder = mock(JwtDecoder.class);
        Jwt userJwt = Jwt.withTokenValue("user-jwt")
                .header("alg", "RS256")
                .subject("alice")
                .claim(SecurityConstants.DETAILS_USER_ID, 1L)
                .claim(SecurityConstants.DETAILS_USERNAME, "alice")
                .claim(SecurityConstants.DETAILS_TENANT_ID, "t-user")
                .build();
        Jwt serviceJwt = Jwt.withTokenValue("svc-jwt")
                .header("alg", "RS256")
                .issuer("https://issuer.example")
                .audience(List.of("receiver"))
                .subject("caller")
                .expiresAt(Instant.parse("2099-01-01T00:00:00Z"))
                .claim(SecurityConstants.TOKEN_USE, SecurityConstants.SERVICE_TOKEN)
                .claim("scope", "reports.write")
                .build();
        when(decoder.decode("user-jwt")).thenReturn(userJwt);
        when(decoder.decode("svc-jwt")).thenReturn(serviceJwt);

        new WebApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        SecurityAutoConfiguration.class,
                        ServletWebSecurityAutoConfiguration.class,
                        ResourceServerAutoConfiguration.class))
                .withUserConfiguration(DualChainConfiguration.class)
                .withBean(JwtDecoder.class, () -> decoder)
                .run(context -> {
                    FilterChainProxy proxy = context.getBean(FilterChainProxy.class);

                    MockHttpServletRequest userReq = new MockHttpServletRequest("GET", "/api/orders");
                    userReq.addHeader("Authorization", "Bearer user-jwt");
                    MockHttpServletResponse userRes = new MockHttpServletResponse();
                    AtomicReference<String> observedUserTenant = new AtomicReference<>();
                    proxy.doFilter(userReq, userRes, (req, res) -> {
                        observedUserTenant.set(TenantContextHolder.getTenantId());
                        userRes.setStatus(204);
                    });
                    assertThat(userRes.getStatus()).isEqualTo(204);
                    assertThat(observedUserTenant.get()).isEqualTo("t-user");
                    assertThat(TenantContextHolder.getTenantId()).isNull();

                    MockHttpServletRequest svcReq = new MockHttpServletRequest("POST", "/internal/report");
                    svcReq.addHeader("Authorization", "Bearer svc-jwt");
                    svcReq.addHeader("X-Tenant-Id", "t-svc");
                    MockHttpServletResponse svcRes = new MockHttpServletResponse();
                    AtomicReference<String> observedSvcTenant = new AtomicReference<>();
                    proxy.doFilter(svcReq, svcRes, (req, res) -> {
                        observedSvcTenant.set(TenantContextHolder.getTenantId());
                        svcRes.setStatus(204);
                    });
                    assertThat(svcRes.getStatus()).isEqualTo(204);
                    assertThat(observedSvcTenant.get()).isEqualTo("t-svc");
                    assertThat(TenantContextHolder.getTenantId()).isNull();
                });
    }

    private static void enableTenantRuntime(boolean allowOverride) {
        TenantProperties props = new TenantProperties();
        props.setEnabled(true);
        props.setAllowHeaderOverrideForSuperAdmin(allowOverride);
        TenantRuntime.configureForTest(props);
    }

    private static void setEagleAuth(String username, String tenantId, String... roles) {
        var authorities = AuthorityUtils.createAuthorityList(roles);
        EagleUser user = new EagleUser(1L, username, "", username, null, null, authorities, tenantId);
        Jwt jwt = Jwt.withTokenValue("token")
                .header("alg", "RS256")
                .subject(username)
                .claim(SecurityConstants.DETAILS_TENANT_ID, tenantId)
                .build();
        SecurityContextHolder.getContext().setAuthentication(new EagleAuthentication(jwt, user, authorities));
    }

    @Configuration(proxyBeanMethods = false)
    @EnableWebSecurity
    static class DualChainConfiguration {

        @Bean
        @org.springframework.core.annotation.Order(0)
        SecurityFilterChain internalChain(HttpSecurity http, JwtDecoder decoder) throws Exception {
            return InternalServiceSecurity.configure(http, decoder, "https://issuer.example", "receiver", "caller")
                    .authorizeHttpRequests(auth -> auth.anyRequest().hasAuthority("SCOPE_reports.write"))
                    .build();
        }

        @Bean
        SecurityFilterChain userChain(HttpSecurity http, ResourceServerSecurityConfig defaults,
                EagleJwtAuthenticationConverter converter) throws Exception {
            return defaults.userSecurityFilterChain(http, converter);
        }
    }
}
