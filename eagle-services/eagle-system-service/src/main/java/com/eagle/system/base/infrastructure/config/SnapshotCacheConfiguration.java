package com.eagle.system.base.infrastructure.config;

import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.cache.Cache;
import org.springframework.cache.annotation.CachingConfigurer;
import org.springframework.cache.interceptor.CacheErrorHandler;
import org.springframework.cache.interceptor.SimpleCacheErrorHandler;
import org.springframework.context.annotation.Configuration;

import java.util.Set;

/** 仅允许已限制回源并发的快照读写降级，失效失败与其他缓存错误继续抛出。 */
@Slf4j
@Configuration(proxyBeanMethods = false)
class SnapshotCacheConfiguration implements CachingConfigurer {

    private static final Set<String> SNAPSHOTS = Set.of("DICT_TYPE", "DICT_TYPES", "DASHBOARD_STATS");

    @Override
    public CacheErrorHandler errorHandler() {
        return new SimpleCacheErrorHandler() {
            @Override
            public void handleCacheGetError(RuntimeException ex, Cache cache, Object key) {
                onFailure(ex, cache, "read");
            }

            @Override
            public void handleCachePutError(RuntimeException ex, Cache cache, Object key, @Nullable Object value) {
                onFailure(ex, cache, "write");
            }

            private void onFailure(RuntimeException ex, Cache cache, String operation) {
                if (!SNAPSHOTS.contains(cache.getName())) {
                    throw ex;
                }
                log.warn("快照降级，区域={} 操作={} 原因={}", cache.getName(), operation, ex.getClass().getSimpleName());
            }
        };
    }
}
