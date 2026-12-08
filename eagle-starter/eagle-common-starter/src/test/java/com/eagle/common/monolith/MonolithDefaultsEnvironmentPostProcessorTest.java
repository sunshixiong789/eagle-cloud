package com.eagle.common.monolith;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.MapPropertySource;
import org.springframework.mock.env.MockEnvironment;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class MonolithDefaultsEnvironmentPostProcessorTest {

    private final MonolithDefaultsEnvironmentPostProcessor postProcessor =
            new MonolithDefaultsEnvironmentPostProcessor();

    @Test
    @DisplayName("非 monolith 部署模式时不应注入单体默认属性源")
    void shouldSkipWhenNotMonolithMode() {
        MockEnvironment environment = new MockEnvironment()
                .withProperty("eagle.deployment.mode", "microservice");

        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getPropertySources()
                .contains(MonolithDefaultsEnvironmentPostProcessor.PROPERTY_SOURCE_NAME)).isFalse();
        assertThat(environment.getProperty("spring.messages.basename")).isNull();
    }

    @Test
    @DisplayName("monolith 模式应自动发现 i18n/*-messages 并注入低优先级 Flyway 默认值")
    void shouldDiscoverI18nBasenamesAndSetFlywayDefaultsWhenMonolith() {
        MockEnvironment environment = new MockEnvironment()
                .withProperty("eagle.deployment.mode", "monolith");

        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getPropertySources()
                .contains(MonolithDefaultsEnvironmentPostProcessor.PROPERTY_SOURCE_NAME)).isTrue();
        String basename = environment.getProperty("spring.messages.basename");
        assertThat(basename).isNotNull();
        assertThat(basename.split(","))
                .contains("messages", "i18n/sample-messages");
        assertThat(environment.getProperty("spring.flyway.locations"))
                .isEqualTo("classpath:db/migration/monolith");
        assertThat(environment.getProperty("spring.flyway.fail-on-missing-locations"))
                .isEqualTo("false");
        assertThat(environment.getProperty("eagle.xxl-job.mode"))
                .isEqualTo("local");
    }

    @Test
    @DisplayName("显式配置的 spring.messages.basename 应覆盖自动发现的低优先级默认值")
    void shouldAllowExplicitConfigToOverrideDefaults() {
        MockEnvironment environment = new MockEnvironment();
        environment.getPropertySources().addFirst(new MapPropertySource("appConfig", Map.of(
                "eagle.deployment.mode", "monolith",
                "spring.messages.basename", "messages,i18n/custom-messages",
                "eagle.xxl-job.mode", "xxl-job"
        )));

        postProcessor.postProcessEnvironment(environment, new SpringApplication());

        assertThat(environment.getProperty("spring.messages.basename"))
                .isEqualTo("messages,i18n/custom-messages");
        assertThat(environment.getProperty("eagle.xxl-job.mode"))
                .isEqualTo("xxl-job");
    }
}
