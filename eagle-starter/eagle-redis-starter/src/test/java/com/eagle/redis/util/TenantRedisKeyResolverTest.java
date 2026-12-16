package com.eagle.redis.util;

import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.common.tenant.TenantProperties;
import com.eagle.common.tenant.TenantRuntime;
import com.eagle.redis.config.RedisCacheConfig;
import com.eagle.redis.lock.RedisDistributedLock;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.data.redis.cache.RedisCache;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link TenantRedisKeyResolver} 及 Redis 租户隔离集成单元测试。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("TenantRedisKeyResolver 多租户键隔离")
class TenantRedisKeyResolverTest {

    @Mock
    private RedissonClient redissonClient;

    @Mock
    private RLock rLock;

    @Mock
    private RedisTemplate<String, Object> redisTemplate;

    @Mock
    private ValueOperations<String, Object> valueOps;

    @Mock
    private StringRedisTemplate stringRedisTemplate;

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
        TenantRuntime.reset();
    }

    @Test
    @DisplayName("多租户关闭时保持原始缓存前缀与原始键名")
    void shouldKeepOriginalPrefixAndKeyWhenTenantDisabled() {
        TenantProperties properties = new TenantProperties();
        properties.setEnabled(false);
        TenantRuntime.configureForTest(properties);
        TenantContextHolder.setTenantId("t1");

        assertThat(TenantRedisKeyResolver.cacheKeyPrefix("eagle:").compute("USER"))
                .isEqualTo("eagle:USER::");
        assertThat(TenantRedisKeyResolver.cacheKeyPrefix("").compute("USER"))
                .isEqualTo("USER::");
        assertThat(TenantRedisKeyResolver.qualify("order:1"))
                .isEqualTo("order:1");
    }

    @Test
    @DisplayName("多租户开启且绑定租户时按租户隔离普通缓存与键名，并豁免全局缓存与 global 前缀")
    void shouldIsolateByTenantAndExemptGlobalsWhenEnabled() {
        enableMultiTenancy();
        TenantContextHolder.setTenantId("t1");

        var prefix = TenantRedisKeyResolver.cacheKeyPrefix("eagle:");
        assertThat(prefix.compute("USER")).isEqualTo("eagle:t:t1:USER::");
        assertThat(prefix.compute("dict")).isEqualTo("eagle:dict::");
        assertThat(TenantRedisKeyResolver.qualify("order:1")).isEqualTo("t:t1:order:1");
        assertThat(TenantRedisKeyResolver.qualify("global:cfg")).isEqualTo("global:cfg");
    }

    @Test
    @DisplayName("平台字典单查和批查共享缓存，其他业务仍按租户分开")
    void shouldShareOnlyDictionaryRegionsWhenTenantsChange() {
        enableMultiTenancy();
        var prefix = TenantRedisKeyResolver.cacheKeyPrefix("eagle:");
        for (String tenant : List.of("alpha", "beta")) {
            TenantContextHolder.setTenantId(tenant);
            assertThat(prefix.compute("DICT_TYPE")).isEqualTo("eagle:DICT_TYPE::");
            assertThat(prefix.compute("DICT_TYPES")).isEqualTo("eagle:DICT_TYPES::");
            assertThat(prefix.compute("DICT_TYPE_PRIVATE")).isEqualTo("eagle:t:" + tenant + ":DICT_TYPE_PRIVATE::");
        }
    }

    @Test
    @DisplayName("多租户开启但未绑定租户时使用 __UNBOUND__ 兜底防止碰撞默认租户")
    void shouldUseUnboundTenantIdWhenTenantNotBound() {
        enableMultiTenancy();
        TenantContextHolder.clear();

        assertThat(TenantRedisKeyResolver.cacheKeyPrefix("eagle:").compute("USER"))
                .isEqualTo("eagle:t:__UNBOUND__:USER::");
        assertThat(TenantRedisKeyResolver.qualify("order:1"))
                .isEqualTo("t:__UNBOUND__:order:1");
    }

    @Test
    @DisplayName("忽略租户作用域时回退到无租户前缀格式")
    void shouldBypassTenantPrefixWhenIgnoringTenant() {
        enableMultiTenancy();
        TenantContextHolder.setTenantId("t1");

        TenantContextHolder.runIgnoringTenant(() -> {
            assertThat(TenantRedisKeyResolver.cacheKeyPrefix("eagle:").compute("USER"))
                    .isEqualTo("eagle:USER::");
            assertThat(TenantRedisKeyResolver.qualify("order:1"))
                    .isEqualTo("order:1");
        });
    }

    @Test
    @DisplayName("RedisCacheManager 动态按当前线程租户上下文解析缓存前缀")
    void shouldComputeDynamicCachePrefixAtRuntime() {
        enableMultiTenancy();

        RedisConnectionFactory connectionFactory = mock(RedisConnectionFactory.class);
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(RedisCacheConfig.class))
                .withBean(RedisConnectionFactory.class, () -> connectionFactory)
                .withPropertyValues(
                        "eagle.redis.key-prefix=eagle:",
                        "eagle.redis.transaction-aware=false"
                )
                .run(context -> {
                    RedisCacheManager manager = context.getBean(RedisCacheManager.class);
                    RedisCache userCache = (RedisCache) manager.getCache("USER");
                    RedisCache dictCache = (RedisCache) manager.getCache("dict");
                    assertThat(userCache).isNotNull();
                    assertThat(dictCache).isNotNull();

                    TenantContextHolder.runAsTenant("t1", () -> {
                        assertThat(userCache.getCacheConfiguration().getKeyPrefixFor("USER"))
                                .isEqualTo("eagle:t:t1:USER::");
                        assertThat(dictCache.getCacheConfiguration().getKeyPrefixFor("dict"))
                                .isEqualTo("eagle:dict::");
                    });

                    TenantContextHolder.runAsTenant("t2", () ->
                            assertThat(userCache.getCacheConfiguration().getKeyPrefixFor("USER"))
                                    .isEqualTo("eagle:t:t2:USER::"));
                });
    }

    @Test
    @DisplayName("RedisDistributedLock 按当前租户隔离锁键名")
    void shouldIsolateDistributedLockKeyByTenant() throws InterruptedException {
        enableMultiTenancy();
        TenantContextHolder.setTenantId("t1");
        when(redissonClient.getLock("lock:t:t1:k")).thenReturn(rLock);
        when(rLock.tryLock(5L, 30L, TimeUnit.SECONDS)).thenReturn(true);
        when(rLock.isHeldByCurrentThread()).thenReturn(true);

        RedisDistributedLock lock = new RedisDistributedLock(redissonClient);
        String result = lock.tryLock("k", 5L, 30L, () -> "ok");

        assertThat(result).isEqualTo("ok");
        verify(redissonClient).getLock("lock:t:t1:k");
        verify(rLock).unlock();
    }

    @Test
    @DisplayName("CacheProtectionUtil 按当前租户隔离缓存键与互斥锁键")
    void shouldIsolateCacheProtectionKeysByTenant() throws InterruptedException {
        enableMultiTenancy();
        TenantContextHolder.setTenantId("t1");
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        when(valueOps.get("t:t1:k")).thenReturn(null);
        when(redissonClient.getLock("eagle:mutex:t:t1:k")).thenReturn(rLock);
        when(rLock.tryLock(3, 10, TimeUnit.SECONDS)).thenReturn(true);
        when(rLock.isHeldByCurrentThread()).thenReturn(true);

        CacheProtectionUtil util = new CacheProtectionUtil(redissonClient, redisTemplate);
        String loaded = util.getWithMutex("k", Duration.ofMinutes(5), () -> "val", String.class);
        assertThat(loaded).isEqualTo("val");
        verify(valueOps).set("t:t1:k", "val", Duration.ofMinutes(5));
        verify(redissonClient).getLock("eagle:mutex:t:t1:k");

        util.evict("k");
        verify(redisTemplate).delete("t:t1:k");
    }

    @SuppressWarnings("unchecked")
    @Test
    @DisplayName("RedisRateLimiter 按当前租户隔离令牌桶与滑动窗口键名")
    void shouldIsolateRateLimiterKeysByTenant() {
        enableMultiTenancy();
        TenantContextHolder.setTenantId("t1");
        when(stringRedisTemplate.execute(any(RedisScript.class), eq(List.of("rate_limit:t:t1:k")),
                eq("10"), eq("5.0"), anyString())).thenReturn(1L);
        when(stringRedisTemplate.execute(any(RedisScript.class), eq(List.of("rate_limit:window:t:t1:k")),
                eq("3"), eq("60000"), anyString(), anyString())).thenReturn(1L);

        RedisRateLimiter limiter = new RedisRateLimiter(stringRedisTemplate);
        assertThat(limiter.tryAcquire("k", 10, 5.0)).isTrue();
        assertThat(limiter.tryAcquireWindow("k", 3, Duration.ofMinutes(1))).isTrue();
    }

    private static void enableMultiTenancy() {
        TenantProperties properties = new TenantProperties();
        properties.setEnabled(true);
        TenantRuntime.configureForTest(properties);
    }
}
