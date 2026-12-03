package com.eagle.outbox;

import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

import java.util.Map;

public class EagleOutboxDefaults implements EnvironmentPostProcessor {

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        // 服务配置可覆盖默认值；表结构由各服务的 Flyway 迁移管理。
        environment.getPropertySources().addLast(new MapPropertySource("eagleOutboxDefaults", Map.of(
                "spring.modulith.events.externalization.mode", "outbox",
                "namastack.outbox.jdbc.schema-initialization.enabled", "false")));
    }
}
