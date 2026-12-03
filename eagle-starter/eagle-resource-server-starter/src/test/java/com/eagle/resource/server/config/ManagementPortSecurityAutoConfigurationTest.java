package com.eagle.resource.server.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.boot.actuate.autoconfigure.endpoint.EndpointAutoConfiguration;
import org.springframework.boot.actuate.autoconfigure.endpoint.web.WebEndpointAutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.security.autoconfigure.SecurityAutoConfiguration;
import org.springframework.boot.security.autoconfigure.web.servlet.ServletWebSecurityAutoConfiguration;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.web.SecurityFilterChain;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link ManagementPortSecurityAutoConfiguration} 自动配置测试。
 */
@DisplayName("ManagementPortSecurityAutoConfiguration")
class ManagementPortSecurityAutoConfigurationTest {

    private final WebApplicationContextRunner contextRunner = new WebApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    SecurityAutoConfiguration.class,
                    ServletWebSecurityAutoConfiguration.class,
                    EndpointAutoConfiguration.class,
                    WebEndpointAutoConfiguration.class,
                    ResourceServerAutoConfiguration.class,
                    ManagementPortSecurityAutoConfiguration.class))
            .withBean(JwtDecoder.class, () -> Mockito.mock(JwtDecoder.class));

    @Test
    @DisplayName("未单独配置管理端口时，不装配 managementPortSecurityFilterChain")
    void shouldNotRegisterWhenManagementPortSameAsServerPort() {
        contextRunner
                .withPropertyValues("server.port=8080")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean("managementPortSecurityFilterChain");
                    assertThat(context).hasSingleBean(SecurityFilterChain.class);
                });
    }

    @Test
    @DisplayName("management.server.port 与 server.port 相同时，不装配 managementPortSecurityFilterChain")
    void shouldNotRegisterWhenManagementPortEqualsServerPort() {
        contextRunner
                .withPropertyValues("server.port=8080", "management.server.port=8080")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean("managementPortSecurityFilterChain");
                    assertThat(context).hasSingleBean(SecurityFilterChain.class);
                });
    }

    @Test
    @DisplayName("配置独立管理端口时，同时保留默认资源服务器链并装配 managementPortSecurityFilterChain")
    void shouldRegisterAlongsideResourceServerChainWhenDifferentPort() {
        contextRunner
                .withPropertyValues("server.port=9090", "management.server.port=19090")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasBean("managementPortSecurityFilterChain");
                    assertThat(context).hasBean("resourceServerSecurityFilterChain");
                    assertThat(context.getBeansOfType(SecurityFilterChain.class)).hasSize(2);
                });
    }
}
