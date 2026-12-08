package com.eagle.redis.util;

import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.common.tenant.TenantRuntime;
import org.jspecify.annotations.Nullable;
import org.springframework.data.redis.cache.CacheKeyPrefix;
import org.springframework.util.StringUtils;

/**
 * 多租户 Redis 键隔离解析器。
 *
 * <p>当 {@link TenantRuntime#isEnabled()} 为 {@code true} 且当前线程未处于忽略租户作用域时，
 * 自动为业务键与非全局缓存名称添加 {@code t:<tenantId>:} 前缀；未绑定租户时使用
 * {@link TenantContextHolder#UNBOUND_TENANT_ID} 兜底，避免与默认租户发生键碰撞。
 *
 * @author eagle
 */
public final class TenantRedisKeyResolver {

    private static final String GLOBAL_KEY_PREFIX = "global:";
    private static final String TENANT_KEY_PREFIX = "t:";

    private TenantRedisKeyResolver() {
        throw new IllegalStateException("Utility class");
    }

    /**
     * 为原始 Redis 键名附加当前租户前缀（开启多租户且非豁免键时）。
     *
     * <p>若多租户未开启、当前线程处于忽略租户作用域，或 {@code rawKey} 以 {@code global:} 开头，
     * 则原样返回 {@code rawKey}。
     *
     * @param rawKey 原始 Redis 键名（不含组件自身固定前缀）
     * @return 解析后的键名
     */
    public static String qualify(String rawKey) {
        if (!TenantRuntime.isEnabled()
                || TenantContextHolder.isIgnoreTenant()
                || rawKey.startsWith(GLOBAL_KEY_PREFIX)) {
            return rawKey;
        }
        return TENANT_KEY_PREFIX + resolveEffectiveTenant() + ":" + rawKey;
    }

    /**
     * 构建动态 {@link CacheKeyPrefix}，在每次缓存读写时根据当前租户上下文实时计算前缀。
     *
     * @param keyPrefix 全局配置的缓存前缀（如 {@code eagle:}，可为空）
     * @return 运行时动态解析租户维度的 {@link CacheKeyPrefix}
     */
    public static CacheKeyPrefix cacheKeyPrefix(@Nullable String keyPrefix) {
        String basePrefix = StringUtils.hasText(keyPrefix) ? keyPrefix : "";
        return cacheName -> {
            if (!TenantRuntime.isEnabled()
                    || TenantContextHolder.isIgnoreTenant()
                    || TenantRuntime.isGlobalCache(cacheName)) {
                return basePrefix + cacheName + CacheKeyPrefix.SEPARATOR;
            }
            return basePrefix + TENANT_KEY_PREFIX + resolveEffectiveTenant() + ":"
                    + cacheName + CacheKeyPrefix.SEPARATOR;
        };
    }

    private static String resolveEffectiveTenant() {
        String tenantId = TenantContextHolder.getTenantId();
        if (tenantId == null || tenantId.isBlank()) {
            return TenantContextHolder.UNBOUND_TENANT_ID;
        }
        return tenantId;
    }
}
