package com.eagle.redis.config;

import com.eagle.common.lock.DistributedLock;
import com.eagle.redis.lock.RedisDistributedLock;
import com.eagle.redis.util.CacheProtectionUtil;
import com.eagle.redis.util.RedisRateLimiter;
import com.eagle.redis.util.RedissonAtomicUtil;
import com.eagle.redis.util.RedissonBloomFilterUtil;
import com.eagle.redis.util.RedissonDelayedQueueUtil;
import com.eagle.redis.util.RedissonRateLimiterUtil;
import com.eagle.redis.util.RedissonTopicUtil;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.redisson.api.RedissonClient;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.cache.CacheManager;
import org.springframework.cache.transaction.TransactionAwareCacheDecorator;
import org.springframework.data.redis.cache.RedisCache;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.serializer.StringRedisSerializer;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

@DisplayName("Redis Starter 自动装配")
class RedisCacheAutoConfigurationTest {

    private final RedisConnectionFactory connectionFactory = mock(RedisConnectionFactory.class);
    private final RedissonClient redissonClient = mock(RedissonClient.class);

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(RedisCacheConfig.class, RedisAutoConfiguration.class))
            .withBean(RedisConnectionFactory.class, () -> connectionFactory)
            .withBean(RedissonClient.class, () -> redissonClient)
            .withBean(StringRedisTemplate.class, () -> mock(StringRedisTemplate.class));

    @Test
    @DisplayName("默认装配分布式锁、Redis 工具与事务感知缓存")
    void shouldConfigureRedisBeansWhenUsingDefaults() {
        runner.run(context -> {
            assertThat(context).hasSingleBean(DistributedLock.class)
                    .hasSingleBean(RedisDistributedLock.class)
                    .hasSingleBean(CacheProtectionUtil.class)
                    .hasSingleBean(RedisRateLimiter.class)
                    .hasSingleBean(RedissonAtomicUtil.class)
                    .hasSingleBean(RedissonBloomFilterUtil.class)
                    .hasSingleBean(RedissonDelayedQueueUtil.class)
                    .hasSingleBean(RedissonRateLimiterUtil.class)
                    .hasSingleBean(RedissonTopicUtil.class);
            var template = context.getBean("redisTemplate", RedisTemplate.class);
            var json = context.getBean("redisJsonSerializer");
            assertThat(template.getConnectionFactory()).isSameAs(connectionFactory);
            assertThat(template.getKeySerializer()).isInstanceOf(StringRedisSerializer.class);
            assertThat(template.getHashKeySerializer()).isInstanceOf(StringRedisSerializer.class);
            assertThat(template.getValueSerializer()).isSameAs(json);
            assertThat(template.getHashValueSerializer()).isSameAs(json);

            var cache = context.getBean(CacheManager.class).getCache("default");
            assertThat(cache).isInstanceOfSatisfying(TransactionAwareCacheDecorator.class, decorated ->
                    assertThat(decorated.getTargetCache()).isInstanceOfSatisfying(RedisCache.class, redisCache -> {
                        var config = redisCache.getCacheConfiguration();
                        assertThat(config.getKeyPrefixFor("default")).isEqualTo("default::");
                        assertThat(config.getAllowCacheNullValues()).isTrue();
                        assertThat(config.getTtlFunction().getTimeToLive("key", "value"))
                                .isEqualTo(Duration.ofMinutes(30));
                    }));
            verifyNoInteractions(connectionFactory, redissonClient);
        });
    }

    @Test
    @DisplayName("独立缓存 TTL 覆盖默认值，并沿用前缀与空值策略")
    void shouldApplyRegionTtlWhenRedisCachePropertiesAreConfigured() {
        runner.withPropertyValues(
                "eagle.redis.default-ttl=15m",
                "eagle.redis.cache-ttls.short-lived=20s",
                "eagle.redis.key-prefix=sample:",
                "eagle.redis.cache-null-values=false",
                "eagle.redis.transaction-aware=false"
        ).run(context -> {
            var manager = context.getBean(RedisCacheManager.class);
            assertCachePolicy(manager, "short-lived", Duration.ofSeconds(20));
            assertCachePolicy(manager, "other", Duration.ofMinutes(15));
        });
    }

    @Test
    @DisplayName("应用提供分布式锁时保留自定义实现")
    void shouldRetainCustomLockWhenApplicationSuppliesOne() {
        DistributedLock customLock = mock(DistributedLock.class);

        runner.withBean(DistributedLock.class, () -> customLock).run(context -> {
            assertThat(context).hasSingleBean(DistributedLock.class);
            assertThat(context.getBean(DistributedLock.class)).isSameAs(customLock);
        });
    }

    private static void assertCachePolicy(RedisCacheManager manager, String name, Duration ttl) {
        assertThat(manager.getCache(name)).isInstanceOfSatisfying(RedisCache.class, cache -> {
            var config = cache.getCacheConfiguration();
            assertThat(config.getTtlFunction().getTimeToLive("key", "value")).isEqualTo(ttl);
            assertThat(config.getKeyPrefixFor(name)).isEqualTo("sample:" + name + "::");
            assertThat(config.getAllowCacheNullValues()).isFalse();
        });
    }
}
