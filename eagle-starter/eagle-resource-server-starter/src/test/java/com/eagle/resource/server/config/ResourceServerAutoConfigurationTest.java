package com.eagle.resource.server.config;

import com.eagle.resource.server.properties.ResourceServerProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link ResourceServerAutoConfiguration} 自动配置测试。
 */
@DisplayName("ResourceServerAutoConfiguration")
class ResourceServerAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(ResourceServerAutoConfiguration.class));

    @Test
    @DisplayName("注册 EagleJwtAuthenticationConverter 并绑定 permit-paths 属性")
    void shouldRegisterConverterAndBindProperties() {
        contextRunner
                .withPropertyValues(
                        "eagle.resource-server.permit-paths[0]=/sms/code",
                        "eagle.resource-server.permit-paths[1]=/auth/refresh")
                .run(context -> {
                    assertThat(context)
                            .hasSingleBean(EagleJwtAuthenticationConverter.class)
                            .hasSingleBean(ResourceServerProperties.class);
                    ResourceServerProperties props = context.getBean(ResourceServerProperties.class);
                    assertThat(props.getPermitPaths()).containsExactly("/sms/code", "/auth/refresh");
                });
    }
}
