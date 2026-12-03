package com.eagle.gateway.config;

import com.eagle.gateway.config.GatewayRateLimitProperties.KeyDimension;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 网关动态治理服务：提供本地 Caffeine 缓存 + Redis 热更新的 IP 黑名单与限流覆盖规则查询。
 *
 * @author eagle
 */
@Slf4j
@Component
@EnableConfigurationProperties(GatewayGovernanceProperties.class)
public class GatewayDynamicGovernanceService {

    private static final String CACHE_KEY = "rules";

    private final GatewayGovernanceProperties properties;
    private final ObjectProvider<StringRedisTemplate> redisTemplateProvider;
    private final ObjectMapper objectMapper;
    private final Cache<String, Set<String>> blockedIpsCache;
    private final Cache<String, Map<String, RateLimitOverride>> rateLimitOverridesCache;

    public GatewayDynamicGovernanceService(GatewayGovernanceProperties properties,
                                           ObjectProvider<StringRedisTemplate> redisTemplateProvider,
                                           ObjectMapper objectMapper) {
        this.properties = properties;
        this.redisTemplateProvider = redisTemplateProvider;
        this.objectMapper = objectMapper;
        Duration ttl = properties.getCacheTtl().isPositive() ? properties.getCacheTtl() : Duration.ofSeconds(5);
        this.blockedIpsCache = Caffeine.newBuilder().expireAfterWrite(ttl).maximumSize(4).build();
        this.rateLimitOverridesCache = Caffeine.newBuilder().expireAfterWrite(ttl).maximumSize(4).build();
    }

    /**
     * 判断客户端 IP 是否命中静态或动态黑名单。
     *
     * @param clientIp 客户端 IP
     * @return 命中返回 {@code true}
     */
    public boolean isIpBlocked(@Nullable String clientIp) {
        if (clientIp == null || clientIp.isBlank() || "unknown".equalsIgnoreCase(clientIp.trim())) {
            return false;
        }
        String normalizedIp = clientIp.trim();
        for (String rule : properties.getBlockedIps()) {
            if (matchesIpRule(normalizedIp, rule)) {
                return true;
            }
        }
        for (String rule : getRedisBlockedIps()) {
            if (matchesIpRule(normalizedIp, rule)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 查询指定限流桶的动态覆盖配置；无覆盖或 Redis 不可用时返回 {@code null}。
     *
     * @param bucketName 限流桶名称
     * @return 覆盖配置，或 {@code null}
     */
    public @Nullable RateLimitOverride findRateLimitOverride(String bucketName) {
        if (bucketName.isBlank()) {
            return null;
        }
        return getRedisRateLimitOverrides().get(bucketName);
    }

    private Set<String> getRedisBlockedIps() {
        if (!properties.isRedisEnabled()) {
            return Set.of();
        }
        Set<String> cached = blockedIpsCache.getIfPresent(CACHE_KEY);
        if (cached != null) {
            return cached;
        }
        Set<String> loaded = loadBlockedIpsFromRedis();
        blockedIpsCache.put(CACHE_KEY, loaded);
        return loaded;
    }

    private Set<String> loadBlockedIpsFromRedis() {
        StringRedisTemplate redisTemplate = redisTemplateProvider.getIfAvailable();
        if (redisTemplate == null) {
            return Set.of();
        }
        try {
            Set<String> members = redisTemplate.opsForSet().members(properties.getBlockedIpsKey());
            if (members == null || members.isEmpty()) {
                return Set.of();
            }
            Set<String> cleaned = new HashSet<>(members.size());
            for (String m : members) {
                if (m != null && !m.isBlank()) {
                    cleaned.add(m.trim());
                }
            }
            return Collections.unmodifiableSet(cleaned);
        } catch (RuntimeException ex) {
            log.warn("Failed to load dynamic blocked IPs from Redis (fail-open): {}", ex.getMessage());
            return Set.of();
        }
    }

    private Map<String, RateLimitOverride> getRedisRateLimitOverrides() {
        if (!properties.isRedisEnabled()) {
            return Map.of();
        }
        Map<String, RateLimitOverride> cached = rateLimitOverridesCache.getIfPresent(CACHE_KEY);
        if (cached != null) {
            return cached;
        }
        Map<String, RateLimitOverride> loaded = loadOverridesFromRedis();
        rateLimitOverridesCache.put(CACHE_KEY, loaded);
        return loaded;
    }

    private Map<String, RateLimitOverride> loadOverridesFromRedis() {
        StringRedisTemplate redisTemplate = redisTemplateProvider.getIfAvailable();
        if (redisTemplate == null) {
            return Map.of();
        }
        try {
            Map<Object, Object> entries = redisTemplate.opsForHash().entries(properties.getRateLimitOverridesKey());
            if (entries.isEmpty()) {
                return Map.of();
            }
            Map<String, RateLimitOverride> parsed = new HashMap<>(entries.size());
            for (Map.Entry<Object, Object> entry : entries.entrySet()) {
                String bucket = entry.getKey() != null ? entry.getKey().toString().trim() : "";
                String rawJson = entry.getValue() != null ? entry.getValue().toString() : "";
                if (bucket.isEmpty() || rawJson.isBlank()) {
                    continue;
                }
                RateLimitOverride override = parseOverride(bucket, rawJson);
                if (override != null) {
                    parsed.put(bucket, override);
                }
            }
            return Collections.unmodifiableMap(parsed);
        } catch (RuntimeException ex) {
            log.warn("Failed to load dynamic rate-limit overrides from Redis (fail-open): {}", ex.getMessage());
            return Map.of();
        }
    }

    private @Nullable RateLimitOverride parseOverride(String bucket, String rawJson) {
        try {
            JsonNode node = objectMapper.readTree(rawJson);
            Integer capacity = node.hasNonNull("capacity") ? node.get("capacity").asInt() : null;
            Double refillRate = node.hasNonNull("refillRate") ? node.get("refillRate").asDouble() : null;
            KeyDimension dimension = parseDimension(node.hasNonNull("dimension") ? node.get("dimension").asString() : null);
            return new RateLimitOverride(capacity, refillRate, dimension);
        } catch (RuntimeException ex) {
            log.warn("Ignored malformed rate-limit override for bucket '{}': {}", bucket, ex.getMessage());
            return null;
        }
    }

    private static @Nullable KeyDimension parseDimension(@Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return KeyDimension.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private static boolean matchesIpRule(String clientIp, @Nullable String rawRule) {
        if (rawRule == null) {
            return false;
        }
        String rule = rawRule.trim();
        if (rule.isEmpty()) {
            return false;
        }
        if (rule.endsWith(".") || rule.endsWith(":")) {
            return clientIp.startsWith(rule);
        }
        return clientIp.equals(rule);
    }

    /**
     * 动态限流覆盖配置。
     */
    public record RateLimitOverride(
            @Nullable Integer capacity,
            @Nullable Double refillRate,
            @Nullable KeyDimension dimension
    ) {
    }
}
