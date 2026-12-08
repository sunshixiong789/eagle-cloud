package com.eagle.monolith.config;

import com.eagle.auth.core.infrastructure.adapter.RemoteAuthorizationAdapter;
import com.eagle.auth.core.infrastructure.config.AuthInternalSecurityConfig;
import com.eagle.auth.core.infrastructure.config.AuthWebSecurityConfig;
import com.eagle.auth.core.infrastructure.config.RememberMeProperties;
import com.eagle.auth.core.infrastructure.security.BlacklistAwareJwtDecoder;
import com.eagle.auth.core.infrastructure.security.LoginRateLimitFilter;
import com.eagle.resource.server.config.ResourceServerAutoConfiguration;
import com.eagle.system.base.infrastructure.config.SystemSecurityConfig;
import com.eagle.system.operations.infrastructure.adapter.OnlineSessionAdapter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurationPackages;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;

import java.io.IOException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

@DisplayName("单体上下文与安全链装配")
class MonolithContextWiringTest {

    @Test
    @DisplayName("monolith 模式下停用微服务独立安全链与远程适配器，并启用单体统一安全链与双域包注册")
    void shouldWireMonolithSecurityAndExcludeMicroserviceConfigs() {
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

        new WebApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(ResourceServerAutoConfiguration.class))
                .withUserConfiguration(
                        MonolithSecurityConfig.class,
                        AuthInternalSecurityConfig.class,
                        AuthWebSecurityConfig.class,
                        SystemSecurityConfig.class,
                        RemoteAuthorizationAdapter.class,
                        OnlineSessionAdapter.class)
                .withBean(LoginRateLimitFilter.class, () -> rateLimitFilter)
                .withBean(SecurityContextRepository.class, HttpSessionSecurityContextRepository::new)
                .withBean(BlacklistAwareJwtDecoder.class, () -> mock(BlacklistAwareJwtDecoder.class))
                .withBean(UserDetailsService.class, () -> mock(UserDetailsService.class))
                .withBean(RememberMeProperties.class, () -> rememberMeProperties)
                .withPropertyValues(
                        "eagle.deployment.mode=monolith",
                        "eagle.authorization.system.enabled=true",
                        "eagle.resource-server.permit-paths[0]=/ws-stomp/**",
                        "eagle.resource-server.permit-paths[1]=/actuator/health/**")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean(AuthInternalSecurityConfig.class);
                    assertThat(context).doesNotHaveBean(AuthWebSecurityConfig.class);
                    assertThat(context).doesNotHaveBean(SystemSecurityConfig.class);
                    assertThat(context).doesNotHaveBean(RemoteAuthorizationAdapter.class);
                    assertThat(context).doesNotHaveBean(OnlineSessionAdapter.class);

                    List<String> packages = AutoConfigurationPackages.get(context);
                    assertThat(packages).contains("com.eagle.auth", "com.eagle.system");

                    FilterChainProxy chain = context.getBean(FilterChainProxy.class);
                    assertThat(status(chain, "/internal/accounts/1", false)).isEqualTo(401);
                    assertThat(status(chain, "/internal/accounts/1", true)).isEqualTo(403);
                    assertThat(status(chain, "/ws-stomp/info", false)).isEqualTo(204);
                    assertThat(status(chain, "/login", false)).isEqualTo(204);
                    assertThat(status(chain, "/users", false)).isEqualTo(401);
                    assertThat(status(chain, "/users", true)).isEqualTo(204);
                });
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
