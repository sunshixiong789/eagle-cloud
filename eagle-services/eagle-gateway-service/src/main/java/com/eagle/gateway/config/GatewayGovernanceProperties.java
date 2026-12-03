package com.eagle.gateway.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * 网关动态治理配置（{@code eagle.gateway.governance.*}）。
 *
 * <p>支持静态 + Redis 动态黑名单 IP 拦截，以及基于 Redis Hash 的运行时限流阈值热覆盖
 * （配合本地短 TTL Caffeine 缓存，兼顾秒级生效与高并发性能，Redis 异常时自动 Fail-Open）。
 *
 * @author eagle
 */
@Data
@ConfigurationProperties(prefix = "eagle.gateway.governance")
public class GatewayGovernanceProperties {

    /**
     * 是否从 Redis 读取动态黑名单与动态限流覆盖规则（local/test 环境可设为 false）。
     */
    private boolean redisEnabled = true;

    /**
     * 本地 Caffeine 缓存动态规则的过期时间（秒级热生效）。
     */
    private Duration cacheTtl = Duration.ofSeconds(5);

    /**
     * 存储动态黑名单 IP / 前缀的 Redis Set 键名。
     */
    private String blockedIpsKey = "gateway:gov:blocked-ips";

    /**
     * 存储动态限流覆盖规则的 Redis Hash 键名（field 为限流桶 name，value 为 JSON）。
     */
    private String rateLimitOverridesKey = "gateway:gov:rate-limit-overrides";

    /**
     * 静态配置的黑名单 IP 或前缀（支持精确 IP 或以 {@code .} / {@code :} 结尾的前缀如 {@code 198.51.100.}）。
     */
    private List<String> blockedIps = new ArrayList<>();

    /**
     * 豁免 IP 黑名单检查的路径模式（Ant 风格）。
     */
    private List<String> blacklistExcludePaths = List.of("/actuator/**", "/fallback/**");
}
