package com.eagle.monolith.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("单体 CORS 配置校验")
class MonolithCorsConfigTest {

    @Test
    @DisplayName("prod 环境允许凭证时禁止使用通配符 *")
    void shouldFailFastWhenProdUsesWildcardWithCredentials() {
        MonolithCorsProperties properties = new MonolithCorsProperties();
        properties.setAllowCredentials(true);
        properties.setAllowedOriginPatterns(List.of("*"));

        MockEnvironment env = new MockEnvironment().withProperty("spring.profiles.active", "prod");
        env.setActiveProfiles("prod");
        MonolithCorsConfig config = new MonolithCorsConfig(properties, env);

        assertThatThrownBy(config::assertSecureCorsInProd)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("allowedOriginPatterns");
    }

    @Test
    @DisplayName("prod 环境配置明确域名时通过校验并成功构建 FilterRegistrationBean")
    void shouldAllowExplicitOriginInProd() {
        MonolithCorsProperties properties = new MonolithCorsProperties();
        properties.setAllowCredentials(true);
        properties.setAllowedOriginPatterns(List.of("https://app.example.com"));

        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("prod");
        MonolithCorsConfig config = new MonolithCorsConfig(properties, env);

        assertThatCode(config::assertSecureCorsInProd).doesNotThrowAnyException();
        assertThat(config.monolithCorsFilter().getUrlPatterns()).containsExactly("/*");
    }

    @Test
    @DisplayName("local 与 dev 环境允许通配符 *")
    void shouldAllowWildcardInDevAndLocal() {
        MonolithCorsProperties properties = new MonolithCorsProperties();
        MockEnvironment env = new MockEnvironment();
        env.setActiveProfiles("local");

        MonolithCorsConfig config = new MonolithCorsConfig(properties, env);
        assertThatCode(config::assertSecureCorsInProd).doesNotThrowAnyException();
    }
}
