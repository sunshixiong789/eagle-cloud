package com.eagle.gateway.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

/**
 * 网关边缘限流配置项（{@code eagle.gateway.rate-limit.*}）。
 *
 * @author eagle
 */
@Data
@ConfigurationProperties(prefix = "eagle.gateway.rate-limit")
public class GatewayRateLimitProperties {

    /**
     * 是否启用边缘限流，默认开启（local/test 环境可关闭以解除 Redis 依赖）。
     */
    private boolean enabled = true;

    /**
     * Redis 不可用或执行异常时是否放行（Fail-Open），避免限流基础设施故障拖垮全站流量。
     */
    private boolean failOpen = true;

    /**
     * 默认桶容量（最大突发请求数）。
     */
    private int defaultCapacity = 200;

    /**
     * 默认令牌填充速率（每秒请求数）。
     */
    private double defaultRefillRate = 100.0;

    /**
     * 豁免限流的路径模式（Ant 风格）。
     */
    private List<String> excludePaths = List.of(
            "/actuator/**",
            "/swagger-ui/**",
            "/swagger-ui.html",
            "/v3/api-docs/**",
            "/favicon.ico",
            "/fallback/**"
    );

    /**
     * 按路径前缀覆盖默认限流阈值的规则列表。
     */
    private List<Rule> rules = new ArrayList<>();

    /**
     * 单条限流规则配置。
     */
    @Data
    public static class Rule {

        /**
         * 桶名称标识（用于 Redis key 隔离与观测）。
         */
        private String name = "custom";

        /**
         * 匹配的路径前缀（如 {@code /login}、{@code /sms}）。
         */
        private String pathPrefix = "/";

        /**
         * 桶容量（最大突发请求数）。
         */
        private int capacity = 20;

        /**
         * 令牌填充速率（每秒请求数）。
         */
        private double refillRate = 5.0;
    }
}
