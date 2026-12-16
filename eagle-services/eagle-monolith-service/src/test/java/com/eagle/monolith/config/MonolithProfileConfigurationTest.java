package com.eagle.monolith.config;

import com.eagle.common.monolith.MonolithDefaultsEnvironmentPostProcessor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.assertj.AssertableApplicationContext;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.Environment;
import org.springframework.util.PlaceholderResolutionException;

import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("单体 profile 配置文件")
class MonolithProfileConfigurationTest {

    private void withProfile(String profile, Consumer<Environment> assertions) {
        new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withConfiguration(AutoConfigurations.of())
                .withPropertyValues("spring.profiles.active=" + profile)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertions.accept(((AssertableApplicationContext) context).getEnvironment());
                });
    }

    @Nested
    @DisplayName("基线与 local")
    class Local {

        @Test
        @DisplayName("启用单体模式、进程内 RestClient/AMQP，且关闭 Consul 并由底座自动发现 i18n/Flyway")
        void shouldConfigureMonolithWithoutConsulOrRabbitMq() {
            withProfile("local", env -> {
                assertThat(env.getProperty("eagle.deployment.mode")).isEqualTo("monolith");
                assertThat(env.getProperty("eagle.amqp.transport")).isEqualTo("in-memory");
                assertThat(env.getProperty("eagle.http-client.in-process-all")).isEqualTo("true");
                assertThat(env.getProperty("eagle.authorization.system.enabled")).isEqualTo("true");
                assertThat(env.getProperty("spring.cloud.consul.enabled")).isEqualTo("false");
                assertThat(env.getProperty("spring.cloud.consul.config.enabled")).isEqualTo("false");
                assertThat(env.getProperty("spring.cloud.consul.discovery.enabled")).isEqualTo("false");
                assertThat(env.getProperty("spring.datasource.url"))
                        .isEqualTo("jdbc:postgresql://localhost:5432/eagle_monolith");
                assertThat(env.getProperty("eagle.oauth.issuer")).isEqualTo("http://localhost:8080");

                new MonolithDefaultsEnvironmentPostProcessor()
                        .postProcessEnvironment((ConfigurableEnvironment) env, new SpringApplication());
                String basename = env.getProperty("spring.messages.basename");
                assertThat(basename).isNotNull();
                assertThat(basename.split(","))
                        .contains("messages", "i18n/auth-messages", "i18n/system-messages");
                assertThat(env.getProperty("spring.flyway.locations"))
                        .isEqualTo("classpath:db/migration/monolith");
                assertThat(env.getProperty("spring.flyway.fail-on-missing-locations"))
                        .isEqualTo("false");
            });
        }
    }

    @Nested
    @DisplayName("prod")
    class Prod {

        @Test
        @DisplayName("生产配置显式限制 OAuth2 授权服务器子日志级别")
        void shouldLimitOAuthLoggerWhenProdIsActive() {
            withProfile("prod", env -> {
                assertThat(env.getProperty("logging.level.org.springframework.security")).isEqualTo("WARN");
                assertThat(env.getProperty("logging.level.org.springframework.security.oauth2.server.authorization"))
                        .isEqualTo("WARN");
            });
        }

        @Test
        @DisplayName("单体在启动期同步管理员之前应初始化 DispatcherServlet")
        void shouldInitializeDispatcherWhenInProcessCallsRunAtStartup() {
            withProfile("prod", env -> assertThat(env.getRequiredProperty(
                    "spring.mvc.servlet.load-on-startup", Integer.class)).isPositive());
        }

        @Test
        @DisplayName("关闭 Swagger、隔离管理端口并保留必填密钥 fail-fast")
        void shouldEnforceProdHardening() {
            withProfile("prod", env -> {
                assertThat(env.getProperty("springdoc.api-docs.enabled")).isEqualTo("false");
                assertThat(env.getProperty("springdoc.swagger-ui.enabled")).isEqualTo("false");
                assertThat(env.getProperty("management.server.port")).isEqualTo("18080");
                assertThat(env.getProperty("logging.structured.format.console")).isEqualTo("ecs");
                assertThatThrownBy(() -> env.getProperty("eagle.admin.password"))
                        .isInstanceOf(PlaceholderResolutionException.class);
                assertThatThrownBy(() -> env.getProperty("eagle.remember-me.key"))
                        .isInstanceOf(PlaceholderResolutionException.class);
                assertThatThrownBy(() -> env.getProperty("eagle.jwt.keystore-location"))
                        .isInstanceOf(PlaceholderResolutionException.class);
                assertThatThrownBy(() -> env.getProperty("eagle.monolith.cors.allowed-origin-patterns"))
                        .isInstanceOf(PlaceholderResolutionException.class);
            });
        }
    }
}
