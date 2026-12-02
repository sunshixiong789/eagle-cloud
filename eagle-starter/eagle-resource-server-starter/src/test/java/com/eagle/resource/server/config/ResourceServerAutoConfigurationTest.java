package com.eagle.resource.server.config;

import com.eagle.resource.server.properties.ResourceServerProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.security.oauth2.server.resource.autoconfigure.OAuth2ResourceServerAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.security.oauth2.jwt.JwtDecoder;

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

    @Test
    @DisplayName("Spring Boot 按 JWKS URI 创建的解码器也必须执行撤销检查")
    void shouldDecorateBootJwksDecoderWithRevocationChecks() {
        contextRunner.withConfiguration(AutoConfigurations.of(
                        OAuth2ResourceServerAutoConfiguration.class, TokenBlacklistAutoConfiguration.class))
                .withPropertyValues("spring.security.oauth2.resourceserver.jwt.jwk-set-uri=https://auth.example/jwks",
                        "spring.security.oauth2.resourceserver.jwt.issuer-uri=https://issuer.example")
                .run(context -> assertThat(context.getBean(JwtDecoder.class))
                        .isInstanceOf(RevocationAwareJwtDecoder.class));
    }
}
