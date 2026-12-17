package com.eagle.system;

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
 * profile 配置文件的完整性回归（system-service）。
 *
 * <p>所有 profile 由 Flyway 迁移表结构，Hibernate 校验实体映射。
 *
 * <p>这里只解析配置、不建任何 bean，因此不需要数据库 / Redis / Consul 在跑。
 *
 * @author sunshixiong
 */
@DisplayName("profile 配置文件")
class ProfileConfigurationTest {

    /**
     * 一并关掉 Consul 配置中心：local profile 把它指向了开发环境的真实地址
     * （118.24.138.189:8500），不关的话每跑一次测试都要走一趟外网，还会因 ACL 返回 403。
     */
    private void withProfile(String profile, Consumer<Environment> assertions) {
        new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withConfiguration(AutoConfigurations.of())
                .withPropertyValues(
                        "spring.profiles.active=" + profile,
                        "spring.cloud.client.ip-address=192.0.2.12",
                        "SERVER_PORT=8082",
                        "spring.cloud.consul.config.enabled=false",
                        "EAGLE_OAUTH_JWK_SET_URI=https://auth.internal.example.com/oauth2/jwks")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertions.accept(((AssertableApplicationContext) context).getEnvironment());
                });
    }

    @Nested
    @DisplayName("local")
    class Local {

        @Test
        @DisplayName("本地环境继承 Hibernate 校验配置")
        void validatesSchema() {
            withProfile("local", env ->
                    assertThat(env.getProperty("spring.jpa.hibernate.ddl-auto")).isEqualTo("validate"));
        }

        @Test
        @DisplayName("关闭服务发现：本机 IP 在 dev 集群内不可达，注册上去只会制造死实例")
        void disablesDiscovery() {
            withProfile("local", env ->
                    assertThat(env.getProperty("spring.cloud.consul.discovery.enabled"))
                            .isEqualTo("false"));
        }

        @Test
        @DisplayName("中间件地址覆盖为开发环境公网地址，绕开 KV 里的容器名")
        void overridesAddressesToDevHost() {
            withProfile("local", env -> {
                assertThat(env.getProperty("spring.datasource.url"))
                        .isEqualTo("jdbc:postgresql://118.24.138.189:5432/eagle_system");
                assertThat(env.getProperty("spring.data.redis.host")).isEqualTo("118.24.138.189");
                assertThat(env.getProperty("spring.rabbitmq.host")).isEqualTo("118.24.138.189");
            });
        }

        @Test
        @DisplayName("消费组带 _local 后缀，不与 dev 的 system 抢同一条队列")
        void isolatesAmqpConsumerGroup() {
            withProfile("local", env ->
                    assertThat(env.getProperty("eagle.amqp.consumer-group"))
                            .isEqualTo("system_consumer_local")
                            .isNotEqualTo("system_consumer"));
        }
    }

    @Nested
    @DisplayName("dev")
    class Dev {

        @Test
        @DisplayName("容器开发环境继承 Hibernate 校验配置")
        void validatesSchema() {
            withProfile("dev", env ->
                    assertThat(env.getProperty("spring.jpa.hibernate.ddl-auto")).isEqualTo("validate"));
        }

        @Test
        @DisplayName("暴露调试用 Actuator 端点")
        void exposesDebugEndpoints() {
            withProfile("dev", env ->
                    assertThat(env.getProperty("management.endpoints.web.exposure.include"))
                            .contains("loggers", "env", "mappings"));
        }
    }

    @Nested
    @DisplayName("prod")
    class Prod {

        @Test
        @DisplayName("ddl-auto=validate：生产禁止运行时改表")
        void locksSchemaToValidate() {
            withProfile("prod", env ->
                    assertThat(env.getProperty("spring.jpa.hibernate.ddl-auto")).isEqualTo("validate"));
        }

        @Test
        @DisplayName("Swagger 关闭、Actuator 收窄且隔离管理端口并启用 ECS 结构化日志")
        void hardensExposure() {
            withProfile("prod", env -> {
                assertThat(env.getProperty("springdoc.api-docs.enabled")).isEqualTo("false");
                assertThat(env.getProperty("management.endpoints.web.exposure.include"))
                        .isEqualTo("health,info,prometheus");
                assertThat(env.getProperty("management.server.port")).isEqualTo("18082");
                assertThat(env.getProperty("spring.cloud.consul.discovery.instance-id"))
                        .isEqualTo("system-192.0.2.12-8082");
                assertThat(env.getProperty("spring.cloud.consul.discovery.query-passing")).isEqualTo("true");
                assertThat(env.getProperty("spring.cloud.consul.discovery.health-check-path"))
                        .isEqualTo("/actuator/health/readiness");
                assertThat(env.getProperty("eagle.storage.type")).isEqualTo("minio");
                assertThat(env.getProperty("spring.security.oauth2.resourceserver.jwt.jwk-set-uri"))
                        .isEqualTo("https://auth.internal.example.com/oauth2/jwks");
                assertThat(env.getProperty("logging.structured.format.console")).isEqualTo("ecs");
                assertThat(env.getProperty("spring.security.oauth2.client.registration.system-to-auth.client-secret"))
                        .isEmpty();
            });
        }
    }
}
