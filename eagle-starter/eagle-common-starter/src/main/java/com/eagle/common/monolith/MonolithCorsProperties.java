package com.eagle.common.monolith;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

/**
 * 单体模式 CORS 配置项（{@code eagle.monolith.cors.*}）。
 */
@Data
@ConfigurationProperties(prefix = "eagle.monolith.cors")
public class MonolithCorsProperties {

    /**
     * 允许的源（支持通配），缺省 {@code *}（prod/staging 环境强制校验禁止 {@code *}）。
     */
    private List<String> allowedOriginPatterns = List.of("*");

    /**
     * 允许的 HTTP 方法。
     */
    private List<String> allowedMethods = List.of("GET", "POST", "PUT", "DELETE", "PATCH", "OPTIONS");

    /**
     * 允许的请求头。
     */
    private List<String> allowedHeaders = List.of("*");

    /**
     * 暴露给前端 JS 读取的响应头。
     */
    private List<String> exposedHeaders = List.of(
            "Authorization", "X-Request-Id", "X-Trace-Id", "Deprecation", "Sunset", "Link");

    /**
     * 是否允许携带 Cookie / Authorization 凭据。
     */
    private boolean allowCredentials = true;

    /**
     * 预检请求缓存秒数。
     */
    private long maxAge = 3600L;
}
