package com.eagle.outbox;

import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

import java.util.Map;

/**
 * 为 {@code eagle-outbox-starter} 注入最低优先级的环境默认值。
 *
 * <p>通过 {@code addLast} 追加到 {@code PropertySource} 链末尾，任何应用配置文件、环境变量或配置中心
 * 显式声明的值都会覆盖此处的默认配置。表结构默认交由各服务的 Flyway 迁移脚本管理。
 */
public class EagleOutboxDefaults implements EnvironmentPostProcessor {

    static final String PROPERTY_SOURCE_NAME = "eagleOutboxDefaults";

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        // 服务配置可覆盖默认值；表结构由各服务的 Flyway 迁移管理。
        environment.getPropertySources().addLast(new MapPropertySource(PROPERTY_SOURCE_NAME, Map.of(
                "spring.modulith.events.externalization.mode", "outbox",
                "spring.modulith.events.jdbc.schema-initialization.enabled", "false",
                "namastack.outbox.jdbc.schema-initialization.enabled", "false")));
    }
}
