package com.eagle.monolith.config;

import org.springdoc.core.models.GroupedOpenApi;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 单体模式 OpenAPI 文档分组配置（替代原网关的多服务文档聚合视图）。
 */
@Configuration(proxyBeanMethods = false)
public class MonolithOpenApiConfig {

    /**
     * 全量接口分组。
     *
     * @return GroupedOpenApi
     */
    @Bean
    public GroupedOpenApi allOpenApiGroup() {
        return GroupedOpenApi.builder()
                .group("all")
                .displayName("Eagle Monolith (All)")
                .packagesToScan("com.eagle.auth", "com.eagle.system", "com.eagle.audit")
                .build();
    }

    /**
     * 认证授权域接口分组。
     *
     * @return GroupedOpenApi
     */
    @Bean
    public GroupedOpenApi authOpenApiGroup() {
        return GroupedOpenApi.builder()
                .group("auth")
                .displayName("Auth Service")
                .packagesToScan("com.eagle.auth")
                .build();
    }

    /**
     * 系统管理域接口分组。
     *
     * @return GroupedOpenApi
     */
    @Bean
    public GroupedOpenApi systemOpenApiGroup() {
        return GroupedOpenApi.builder()
                .group("system")
                .displayName("System Service")
                .packagesToScan("com.eagle.system")
                .build();
    }
}
