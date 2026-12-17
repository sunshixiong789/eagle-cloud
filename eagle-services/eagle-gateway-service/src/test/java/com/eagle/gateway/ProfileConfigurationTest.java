package com.eagle.gateway;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.assertj.AssertableApplicationContext;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.Environment;

import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * profile 配置文件完整性回归（gateway-service）。
 *
 * @author eagle
 */
@DisplayName("gateway profile 配置文件")
class ProfileConfigurationTest {

    private void withProfile(String profile, Consumer<Environment> assertions, String... extraProperties) {
        String[] baseProps = {
                "spring.profiles.active=" + profile,
                "spring.cloud.consul.config.enabled=false"
        };
        String[] allProps = new String[baseProps.length + extraProperties.length];
        System.arraycopy(baseProps, 0, allProps, 0, baseProps.length);
        System.arraycopy(extraProperties, 0, allProps, baseProps.length, extraProperties.length);

        new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withConfiguration(AutoConfigurations.of())
                .withPropertyValues(allProps)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertions.accept(((AssertableApplicationContext) context).getEnvironment());
                });
    }

    @Nested
    @DisplayName("local")
    class Local {

        @Test
        @DisplayName("关闭服务发现，使用本地静态路由 URI 与 OpenAPI static-targets")
        void usesLocalStaticTargets() {
            withProfile("local", env -> {
                assertThat(env.getProperty("spring.cloud.consul.discovery.enabled")).isEqualTo("false");
                assertThat(env.getProperty("eagle.gateway.routes.auth-uri")).isEqualTo("http://localhost:9090");
                assertThat(env.getProperty("eagle.gateway.routes.system-uri")).isEqualTo("http://localhost:8082");
                assertThat(env.getProperty("eagle.gateway.openapi.discovery-enabled")).isEqualTo("false");
                assertThat(env.getProperty("eagle.gateway.openapi.static-targets.auth"))
                        .isEqualTo("http://localhost:9090");
                assertThat(env.getProperty("eagle.gateway.openapi.static-targets.system"))
                        .isEqualTo("http://localhost:8082");
                assertThat(env.getProperty("eagle.gateway.rate-limit.enabled")).isEqualTo("false");
                assertThat(env.getProperty("management.server.port")).isNull();
            });
        }
    }

    @Nested
    @DisplayName("dev")
    class Dev {

        @Test
        @DisplayName("使用 lb:// 路由并暴露调试 Actuator 端点")
        void exposesDebugEndpointsAndLbRoutes() {
            withProfile("dev", env -> {
                assertThat(env.getProperty("eagle.gateway.routes.auth-uri")).isEqualTo("lb://auth");
                assertThat(env.getProperty("eagle.gateway.routes.system-uri")).isEqualTo("lb://system");
                assertThat(env.getProperty("management.endpoints.web.exposure.include"))
                        .contains("loggers", "env", "mappings", "gateway");
                assertThat(env.getProperty("management.server.port")).isNull();
            });
        }
    }

    @Nested
    @DisplayName("prod")
    class Prod {

        @Test
        @DisplayName("关闭 Swagger，收窄 Actuator，绑定 WebSocket 与 CORS 白名单并抬高 Tomcat 连接数")
        void hardensProductionConfiguration() {
            withProfile("prod", env -> {
                assertThat(env.getProperty("springdoc.api-docs.enabled")).isEqualTo("false");
                assertThat(env.getProperty("springdoc.swagger-ui.enabled")).isEqualTo("false");
                assertThat(env.getProperty("eagle.gateway.openapi.discovery-enabled")).isEqualTo("false");
                assertThat(env.getProperty("management.endpoints.web.exposure.include"))
                        .isEqualTo("health,info,prometheus");
                assertThat(env.getProperty("management.server.port")).isEqualTo("18080");
                assertThat(env.getProperty("spring.cloud.consul.discovery.instance-id"))
                        .isEqualTo("gateway-server-192.0.2.12-8080");
                assertThat(env.getProperty("spring.cloud.consul.discovery.query-passing")).isEqualTo("true");
                assertThat(env.getProperty("spring.cloud.consul.discovery.health-check-path"))
                        .isEqualTo("/actuator/health/readiness");
                assertThat(env.getProperty("logging.structured.format.console")).isEqualTo("ecs");
                assertThat(env.getProperty("eagle.gateway.cors.allowed-origin-patterns"))
                        .isEqualTo("https://eagle.example.com");
                assertThat(env.getProperty("spring.cloud.gateway.server.webmvc.websocket.allowed-origin-patterns"))
                        .isEqualTo("https://eagle.example.com");
                assertThat(env.getProperty("server.tomcat.max-connections")).isEqualTo("20000");
            }, "CORS_ALLOWED_ORIGINS=https://eagle.example.com", "CONSUL_INSTANCE_IP=192.0.2.12", "SERVER_PORT=8080");
        }
    }
}
