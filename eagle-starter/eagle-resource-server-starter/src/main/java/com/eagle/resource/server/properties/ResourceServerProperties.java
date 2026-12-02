package com.eagle.resource.server.properties;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

/**
 * 资源服务器配置属性。
 *
 * <p>OpenAPI / Swagger UI 相关配置已迁移到 {@code eagle.openapi.*}
 * （由 {@code eagle-openapi-starter} 提供）。
 *
 * @author eagle
 */
@Data
@ConfigurationProperties(prefix = "eagle.resource-server")
public class ResourceServerProperties {

    /**
     * 额外放行的请求路径（Servlet 用 Ant 语法，WebFlux 用 PathPattern 语法），会合并到默认白名单中。
     *
     * <p>默认已放行：{@code /public/**}、{@code /actuator/health}、{@code /actuator/info}、
     * Swagger UI 相关路径（{@code /swagger-ui/**}、{@code /v3/api-docs/**} 等）。
     *
     * <p>示例：
     * <pre>{@code
     * eagle:
     *   resource-server:
     *     permit-paths:
     *       - /sms/code
     *       - /auth/refresh
     * }</pre>
     */
    private List<String> permitPaths = new ArrayList<>();

    /**
     * 服务间内部调用共享令牌（为空时不强制校验）。
     */
    private String internalToken = "";

    /**
     * 资源服务器 JWT 撤销黑名单校验配置。
     */
    private TokenBlacklist tokenBlacklist = new TokenBlacklist();

    @Data
    public static class TokenBlacklist {

        /**
         * 是否启用 Redis Token 撤销黑名单校验，默认 true（需类路径与容器中存在 StringRedisTemplate）。
         */
        private boolean enabled = true;

        /**
         * Redis 黑名单 Key 前缀，需与授权服务器撤销写入保持一致。
         */
        private String keyPrefix = "token:blacklist:";

        /**
         * Redis 不可用时是否放行（fail-open），默认 true 避免基础设施抖动雪崩。
         */
        private boolean failOpen = true;
    }
}
