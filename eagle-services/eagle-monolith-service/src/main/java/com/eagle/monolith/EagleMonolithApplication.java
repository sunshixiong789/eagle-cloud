package com.eagle.monolith;

import com.eagle.audit.config.EnableEagleAuditLogController;
import com.eagle.common.monolith.ExcludeNestedSpringBootApplicationsFilter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.AutoConfigurationPackage;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.event.EventListener;
import org.springframework.core.env.Environment;

import java.util.Optional;

/**
 * Eagle Cloud 单体聚合启动入口。
 *
 * <p>将 {@code eagle-auth-service} 与 {@code eagle-system-service} 聚合为单个可执行进程，
 * 基于通用 Starter 自动装配（无网关前缀剥离与内部路径阻断、进程内 {@code RestClient}、
 * 进程内事件分发与多模块 Flyway 自动发现），不依赖 Gateway、Consul 与 RabbitMQ。
 *
 * <p>主类位于 {@code com.eagle.monolith}，通过 {@link ExcludeNestedSpringBootApplicationsFilter}
 * 自动排除模块自有 {@code @SpringBootApplication} 主类，并通过 {@link AutoConfigurationPackage}
 * 注册业务实体与 Repository 基础包。
 */
@Slf4j
@SpringBootApplication(excludeName = {
        "org.springframework.boot.rabbitmq.autoconfigure.RabbitAutoConfiguration",
        "org.springframework.boot.rabbitmq.autoconfigure.health.RabbitHealthContributorAutoConfiguration"
})
@ComponentScan(
        basePackages = {"com.eagle.monolith", "com.eagle.auth", "com.eagle.system"},
        excludeFilters = @ComponentScan.Filter(
                type = FilterType.CUSTOM,
                classes = ExcludeNestedSpringBootApplicationsFilter.class))
@AutoConfigurationPackage(basePackages = {"com.eagle.auth", "com.eagle.system"})
@ConfigurationPropertiesScan(basePackages = {"com.eagle.monolith", "com.eagle.auth", "com.eagle.system"})
@EnableCaching
@EnableEagleAuditLogController
public class EagleMonolithApplication {

    private final Environment env;

    public EagleMonolithApplication(Environment env) {
        this.env = env;
    }

    /**
     * 单体应用主入口。
     *
     * @param args 启动参数
     */
    public static void main(String[] args) {
        SpringApplication.run(EagleMonolithApplication.class, args);
    }

    /**
     * 应用就绪后打印关键访问端点。
     */
    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        String port = Optional.ofNullable(env.getProperty("server.port")).orElse("8080");
        String contextPath = Optional.ofNullable(env.getProperty("server.servlet.context-path")).orElse("");
        String baseUrl = "http://localhost:" + port + contextPath;

        log.info(
                """

                        ╔══════════════════════════════════════════════════════════════╗
                        ║  🚀 Eagle Monolith Started Successfully!                     ║
                        ╠══════════════════════════════════════════════════════════════╣
                        ║  📚 Swagger UI:      {}║
                        ║  📖 API Docs:        {}║
                        ║  🔐 OAuth2 Token:    {}║
                        ║  👤 Login Form:      {}║
                        ╚══════════════════════════════════════════════════════════════╝
                        """,
                padRight(baseUrl + "/swagger-ui.html", 38),
                padRight(baseUrl + "/v3/api-docs", 38),
                padRight(baseUrl + "/oauth2/token", 38),
                padRight(baseUrl + "/login", 38));
    }

    private static String padRight(String s, int n) {
        if (s.length() > n) {
            return s.substring(0, n - 3) + "...";
        }
        return String.format("%-" + n + "s", s);
    }
}
