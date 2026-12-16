package com.eagle.monolith.config;

import com.eagle.amqp.config.EagleAmqpAutoConfiguration;
import com.eagle.amqp.publisher.InMemoryDomainEventPublisher;
import com.eagle.auth.core.infrastructure.config.AuthInternalSecurityConfig;
import com.eagle.auth.core.infrastructure.config.AuthWebSecurityConfig;
import com.eagle.auth.core.infrastructure.config.RememberMeProperties;
import com.eagle.auth.core.infrastructure.security.BlacklistAwareJwtDecoder;
import com.eagle.auth.core.infrastructure.security.LoginRateLimitFilter;
import com.eagle.common.constant.SecurityConstants;
import com.eagle.common.monolith.MonolithWebAutoConfiguration;
import com.eagle.datajpa.flyway.MonolithFlywayAutoConfiguration;
import com.eagle.http.client.config.EagleOAuth2RestClientAutoConfiguration;
import com.eagle.http.client.config.EagleRestClientAutoConfiguration;
import com.eagle.http.client.support.EagleOAuth2RestServiceClientFactory;
import com.eagle.monolith.EagleMonolithApplication;
import com.eagle.resource.server.config.ResourceServerAutoConfiguration;
import com.eagle.system.base.infrastructure.config.SystemSecurityConfig;
import com.eagle.system.operations.domain.port.ServiceDiscoveryProbePort;
import com.eagle.system.operations.infrastructure.adapter.LocalRuntimeProbeAdapter;
import com.eagle.system.userrole.application.service.AuthorizationQueryApplicationService;
import com.eagle.system.userrole.infrastructure.adapter.SystemJwtAuthenticationConverter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springdoc.core.models.GroupedOpenApi;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.boot.http.converter.autoconfigure.HttpMessageConvertersAutoConfiguration;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.restclient.autoconfigure.RestClientAutoConfiguration;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@DisplayName("单体上下文与通用 Starter 协同装配")
class MonolithContextWiringTest {

    @Test
    @DisplayName("monolith 模式下由通用 Starter 装配 CORS/Flyway/InProcess/InMemory，并复用 AuthWebSecurityConfig 放行与阻断")
    void shouldWireSharedMonolithStartersAndAuthSecurity() {
        LoginRateLimitFilter rateLimitFilter = mock(LoginRateLimitFilter.class);
        try {
            doAnswer(invocation -> {
                FilterChain chain = invocation.getArgument(2);
                chain.doFilter(
                        invocation.getArgument(0, HttpServletRequest.class),
                        invocation.getArgument(1, HttpServletResponse.class));
                return null;
            }).when(rateLimitFilter).doFilter(any(), any(), any());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }

        RememberMeProperties rememberMeProperties = new RememberMeProperties();
        rememberMeProperties.setKey("monolith-test-remember-me-key");
        var authorization = mock(AuthorizationQueryApplicationService.class);
        var decoder = mock(BlacklistAwareJwtDecoder.class);
        var jwt = Jwt.withTokenValue("original").header("alg", "RS256").subject("alice")
                .claim(SecurityConstants.DETAILS_USER_ID, 42L)
                .claim(SecurityConstants.DETAILS_ROLES, List.of("admin")).build();
        when(decoder.decode("original")).thenReturn(jwt);
        when(authorization.isGrantCurrent(42L, null, List.of("admin"))).thenReturn(true, false);

        new WebApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        JacksonAutoConfiguration.class,
                        HttpMessageConvertersAutoConfiguration.class,
                        RestClientAutoConfiguration.class,
                        ResourceServerAutoConfiguration.class,
                        MonolithWebAutoConfiguration.class,
                        MonolithFlywayAutoConfiguration.class,
                        EagleRestClientAutoConfiguration.class,
                        EagleOAuth2RestClientAutoConfiguration.class,
                        EagleAmqpAutoConfiguration.class))
                .withUserConfiguration(
                        MonolithOpenApiConfig.class,
                        AuthInternalSecurityConfig.class,
                        AuthWebSecurityConfig.class,
                        SystemSecurityConfig.class,
                        SystemJwtAuthenticationConverter.class,
                        LocalRuntimeProbeAdapter.class)
                .withBean(LoginRateLimitFilter.class, () -> rateLimitFilter)
                .withBean(SecurityContextRepository.class, HttpSessionSecurityContextRepository::new)
                .withBean(BlacklistAwareJwtDecoder.class, () -> decoder)
                .withBean(AuthorizationQueryApplicationService.class, () -> authorization)
                .withBean(UserDetailsService.class, () -> mock(UserDetailsService.class))
                .withBean(RememberMeProperties.class, () -> rememberMeProperties)
                .withPropertyValues(
                        "eagle.deployment.mode=monolith",
                        "eagle.amqp.transport=in-memory",
                        "eagle.http-client.in-process-all=true",
                        "eagle.authorization.system.enabled=true",
                        "eagle.resource-server.permit-paths[0]=/ws-stomp/**",
                        "eagle.resource-server.permit-paths[1]=/actuator/health/**")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean(AuthInternalSecurityConfig.class);
                    assertThat(context).doesNotHaveBean(SystemSecurityConfig.class);
                    assertThat(context).hasSingleBean(AuthWebSecurityConfig.class);
                    assertThat(context).hasSingleBean(FlywayMigrationStrategy.class);
                    assertThat(context).hasSingleBean(InMemoryDomainEventPublisher.class);
                    assertThat(context).hasSingleBean(EagleOAuth2RestServiceClientFactory.class);
                    assertThat(context.getBean(ServiceDiscoveryProbePort.class))
                            .isInstanceOf(LocalRuntimeProbeAdapter.class);
                    assertThat(context.getBeansOfType(GroupedOpenApi.class))
                            .containsKeys("allOpenApiGroup", "authOpenApiGroup", "systemOpenApiGroup");

                    FilterChainProxy chain = context.getBean(FilterChainProxy.class);
                    assertThat(status(chain, "/internal/accounts/1", false)).isEqualTo(401);
                    assertThat(status(chain, "/internal/accounts/1", true)).isEqualTo(403);
                    assertThat(status(chain, "/ws-stomp/info", false)).isEqualTo(204);
                    assertThat(status(chain, "/login", false)).isEqualTo(204);
                    assertThat(status(chain, "/users", false)).isEqualTo(401);
                    assertThat(status(chain, "/users", true)).isEqualTo(204);
                    assertThat(bearerStatus(chain)).isEqualTo(204);
                    assertThat(bearerStatus(chain)).isEqualTo(401);
                });
    }

    @Test
    @DisplayName("EagleMonolithApplication 就绪监听应正常记录启动摘要并处理超长上下文路径")
    void shouldLogStartupSummarySafely() {
        MockEnvironment shortEnv = new MockEnvironment()
                .withProperty("server.port", "8080")
                .withProperty("server.servlet.context-path", "");
        new EagleMonolithApplication(shortEnv).onApplicationReady();

        MockEnvironment longEnv = new MockEnvironment()
                .withProperty("server.port", "18080")
                .withProperty("server.servlet.context-path", "/very-long-monolith-context-path-for-padding");
        new EagleMonolithApplication(longEnv).onApplicationReady();
    }

    private static int bearerStatus(FilterChainProxy chain) throws Exception {
        var request = new MockHttpServletRequest("GET", "/users");
        request.addHeader("Authorization", "Bearer original");
        var response = new MockHttpServletResponse();
        chain.doFilter(request, response, (req, res) -> response.setStatus(204));
        return response.getStatus();
    }

    private static int status(FilterChainProxy chain, String path, boolean authenticated) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", path);
        if (authenticated) {
            var sessionAuth = new TestingAuthenticationToken("admin", null, "ROLE_admin");
            request.getSession().setAttribute(
                    HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,
                    new SecurityContextImpl(sessionAuth));
        }
        MockHttpServletResponse response = new MockHttpServletResponse();
        chain.doFilter(request, response, (req, res) -> response.setStatus(204));
        return response.getStatus();
    }
}
