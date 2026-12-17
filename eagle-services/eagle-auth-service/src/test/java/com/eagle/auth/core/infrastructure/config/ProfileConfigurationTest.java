package com.eagle.auth.core.infrastructure.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.assertj.AssertableApplicationContext;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.core.env.Environment;
import org.springframework.util.PlaceholderResolutionException;

import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * profile 配置文件的完整性回归。
 *
 * <p>盯住一类只在启动时才暴露的问题：基线 application.yml 里那些**故意不给默认值**的占位符
 * （缺失即 fail-fast），在 dev/prod 下由 Consul KV 填上，但 local **不读 KV**——
 * 一旦有人往基线新增一个无默认值的 {@code ${VAR}} 而忘了在 application-local.yml 补默认值，
 * 本地就会直接 {@code Could not resolve placeholder} 起不来，且只有真正跑一次才会发现。
 *
 * <p>这里只解析配置、不建任何 bean，因此不需要数据库 / Redis / Consul 在跑。
 *
 * @author sunshixiong
 */
@DisplayName("profile 配置文件")
class ProfileConfigurationTest {

    @Test
    @DisplayName("App 客户端默认授权列表应移除淘宝登录并保留其他登录方式")
    void shouldOnlyConfigureActiveAppGrants() {
        assertThat(new OAuthAppClientProperties().getAuthorizationGrantTypes())
                .doesNotContain("taobao_app");
        withProfile("local", env -> {
            assertThat(env.getRequiredProperty("eagle.oauth.app-client.authorization-grant-types").split(","))
                    .containsExactlyInAnyOrder(
                            "refresh_token", "sms_code", "wechat_app", "wechat_mini_program", "apple_app", "tenant_switch");
            assertThat(env.getRequiredProperty("eagle.oauth.default-client.authorization-grant-types").split(","))
                    .contains("tenant_switch");
        });
    }

    /**
     * 只跑配置解析：不注册自动配置，避免连数据库 / Redis。
     *
     * <p>所有测试显式关闭 Consul 配置中心，避免 dev 和 prod 解析配置时连接真实基础设施。
     */
    private void withProfile(String profile, Consumer<Environment> assertions) {
        new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withConfiguration(AutoConfigurations.of())
                .withPropertyValues(
                        "spring.profiles.active=" + profile,
                        "spring.cloud.client.ip-address=192.0.2.12",
                        "SERVER_PORT=9090",
                        "spring.cloud.consul.config.enabled=false")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertions.accept(((AssertableApplicationContext) context).getEnvironment());
                });
    }

    @Nested
    @DisplayName("local")
    class Local {

        @Test
        @DisplayName("本机运行默认连接本地中间件")
        void shouldDefaultToLocalInfrastructure() {
            withProfile("local", env -> {
                assertThat(env.getProperty("spring.datasource.url"))
                        .isEqualTo("jdbc:postgresql://localhost:5432/eagle_auth");
                assertThat(env.getProperty("spring.data.redis.host")).isEqualTo("127.0.0.1");
                assertThat(env.getProperty("spring.rabbitmq.host")).isEqualTo("localhost");
            });
        }

        @Test
        @DisplayName("地址覆盖用 LOCAL_* 变量名，避免被 KV 的同名键顶掉")
        void addressOverrideUsesDistinctVariableNames() {
            new ApplicationContextRunner()
                    .withInitializer(new ConfigDataApplicationContextInitializer())
                    .withConfiguration(AutoConfigurations.of())
                    .withPropertyValues(
                            "spring.profiles.active=local",
                            "spring.cloud.consul.config.enabled=false",
                            "LOCAL_DB_HOST=localhost",
                            "DB_HOST=postgres")
                    .run(context -> assertThat(((AssertableApplicationContext) context)
                            .getEnvironment().getProperty("spring.datasource.url"))
                            .isEqualTo("jdbc:postgresql://localhost:5432/eagle_auth"));
        }

        @Test
        @DisplayName("本机默认不连接 Consul，启用 KV 也不会开启服务注册")
        void disablesDiscovery() {
            withProfile("local", env -> {
                assertThat(env.getProperty("spring.cloud.consul.enabled")).isEqualTo("false");
                assertThat(env.getProperty("spring.cloud.consul.discovery.enabled")).isEqualTo("false");
                assertThat(env.getProperty("spring.cloud.consul.discovery.catalog-services-watch.enabled"))
                        .isEqualTo("false");
                assertThat(env.getProperty("spring.cloud.consul.service-registry.auto-registration.enabled"))
                        .isEqualTo("false");
            });
        }

        @Test
        @DisplayName("issuer 指向本机，不沿用 KV 里的 dev 域名")
        void usesLocalIssuer() {
            withProfile("local", env ->
                    assertThat(env.getProperty("eagle.oauth.issuer"))
                            .isEqualTo("http://localhost:9090"));
        }

        @Test
        @DisplayName("消费组带 _local 后缀，不与 dev 的 auth 抢同一条队列")
        void isolatesAmqpConsumerGroup() {
            withProfile("local", env ->
                    assertThat(env.getProperty("eagle.amqp.consumer-group"))
                            .isEqualTo("auth_consumer_local")
                            .isNotEqualTo("auth_consumer"));
        }

        @Test
        @DisplayName("未提供密钥时不使用兜底值")
        void keepsSecretsFailFast() {
            withProfile("local", env -> {
                assertThatThrownBy(() -> env.getProperty("eagle.admin.password"))
                        .isInstanceOf(PlaceholderResolutionException.class);
                assertThatThrownBy(() -> env.getProperty("eagle.remember-me.key"))
                        .isInstanceOf(PlaceholderResolutionException.class);
            });
        }
    }

    @Nested
    @DisplayName("dev")
    class Dev {

        @Test
        @DisplayName("保持服务注册开启：容器内需要注册进 Consul 供网关路由")
        void keepsDiscoveryEnabled() {
            // config.enabled 不在此断言 —— withProfile 为避免测试走外网把它强制关掉了。
            withProfile("dev", env ->
                    assertThat(env.getProperty("spring.cloud.consul.discovery.enabled"))
                            .isEqualTo("true"));
        }

        @Test
        @DisplayName("不覆盖任何连接地址：dev 跑在 compose 网络内，容器名可直接解析")
        void keepsKvSuppliedAddresses() {
            // 与 local 相反：dev 必须让 KV 的 DB_HOST=postgres 等原样生效，
            // profile 文件一旦写死地址，KV 就再也改不动了。
            // 无 KV 时占位符回落到基线默认值；关键是不能出现 local 那个写死的公网地址。
            withProfile("dev", env -> {
                assertThat(env.getProperty("spring.datasource.url"))
                        .isEqualTo("jdbc:postgresql://localhost:5432/eagle_auth");
                assertThat(env.getProperty("spring.data.redis.host")).isEqualTo("127.0.0.1");
            });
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
        @DisplayName("生产配置显式限制 OAuth2 授权服务器子日志级别")
        void shouldLimitOAuthLoggerWhenProdIsActive() {
            withProfile("prod", env -> {
                assertThat(env.getProperty("logging.level.org.springframework.security")).isEqualTo("WARN");
                assertThat(env.getProperty("logging.level.org.springframework.security.oauth2.server.authorization"))
                        .isEqualTo("WARN");
            });
        }

        @Test
        @DisplayName("Swagger 与 api-docs 强制关闭")
        void disablesSwagger() {
            withProfile("prod", env -> {
                assertThat(env.getProperty("springdoc.api-docs.enabled")).isEqualTo("false");
                assertThat(env.getProperty("springdoc.swagger-ui.enabled")).isEqualTo("false");
            });
        }

        @Test
        @DisplayName("Actuator 收窄到 health/info/prometheus，不暴露 env/mappings，且隔离管理端口与启用 ECS 日志")
        void narrowsActuator() {
            withProfile("prod", env -> {
                String include = env.getProperty("management.endpoints.web.exposure.include");
                assertThat(include).isEqualTo("health,info,prometheus");
                assertThat(include).doesNotContain("env", "mappings", "beans");
                assertThat(env.getProperty("management.server.port")).isEqualTo("19090");
                assertThat(env.getProperty("spring.cloud.consul.discovery.instance-id"))
                        .isEqualTo("auth-192.0.2.12-9090");
                assertThat(env.getProperty("spring.cloud.consul.discovery.query-passing")).isEqualTo("true");
                assertThat(env.getProperty("spring.cloud.consul.discovery.health-check-path"))
                        .isEqualTo("/actuator/health/readiness");
                assertThat(env.getProperty("spring.session.data.redis.namespace")).isEqualTo("eagle:auth:sessions");
                assertThat(env.getProperty("logging.structured.format.console")).isEqualTo("ecs");
            });
        }

        @Test
        @DisplayName("不给任何必填机密兜底默认值，缺失即 fail-fast")
        void keepsSecretsFailFast() {
            // prod 下这些值只能来自 Consul KV / 环境变量；profile 文件里写死默认值会让
            // 「忘配置」变成「用弱默认值静默上线」，这里守住不回退。
            // 未注入时占位符无法解析，取值即抛 —— 这正是期望的 fail-fast 行为。
            withProfile("prod", env -> {
                assertThatThrownBy(() -> env.getProperty("eagle.admin.password"))
                        .as("prod 的 admin 密码不该有兜底默认值")
                        .isInstanceOf(PlaceholderResolutionException.class);
                assertThatThrownBy(() -> env.getProperty("eagle.remember-me.key"))
                        .as("prod 的 remember-me key 不该有兜底默认值")
                        .isInstanceOf(PlaceholderResolutionException.class);
                assertThatThrownBy(() -> env.getProperty("eagle.jwt.keystore-location"))
                        .as("prod 的 JWT 密钥库路径不该回落到 classpath 默认值")
                        .isInstanceOf(PlaceholderResolutionException.class);
                assertThat(env.getProperty("spring.security.oauth2.client.registration.auth-to-system.client-secret"))
                        .isEmpty();
            });
        }
    }
}
