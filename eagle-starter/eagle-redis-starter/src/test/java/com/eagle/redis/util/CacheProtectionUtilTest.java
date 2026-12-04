package com.eagle.redis.util;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link CacheProtectionUtil}.
 */
@ExtendWith(MockitoExtension.class)
class CacheProtectionUtilTest {

    private static final String CACHE_KEY = "product:123";
    private static final String MUTEX_KEY = "eagle:mutex:" + CACHE_KEY;
    private static final String NULL_PLACEHOLDER = "__NULL__";
    private static final Duration CACHE_TTL = Duration.ofMinutes(10);
    @Mock
    private RedissonClient redissonClient;
    @Mock
    private RedisTemplate<String, Object> redisTemplate;
    @Mock
    private ValueOperations<String, Object> valueOps;
    @Mock
    private RLock rLock;
    @Mock
    private Supplier<String> loader;
    private CacheProtectionUtil cacheProtectionUtil;

    @BeforeEach
    void setUp() {
        cacheProtectionUtil = new CacheProtectionUtil(redissonClient, redisTemplate);
    }

    @Nested
    @DisplayName("getWithMutex")
    class GetWithMutex {

        @BeforeEach
        void setUpOpsForValue() {
            when(redisTemplate.opsForValue()).thenReturn(valueOps);
        }

        @Test
        @DisplayName("首次查询命中缓存时跳过锁与加载器")
        void shouldReturnCachedValueWhenFirstReadHits() {
            when(valueOps.get(CACHE_KEY)).thenReturn("cached-product");

            assertThat(getWithMutex()).isEqualTo("cached-product");
            verifyNoInteractions(redissonClient, loader);
        }

        @Test
        @DisplayName("首次查询命中空值占位符时跳过锁与加载器")
        void shouldReturnNullWhenFirstReadHitsPlaceholder() {
            when(valueOps.get(CACHE_KEY)).thenReturn(NULL_PLACEHOLDER);

            assertThat(getWithMutex()).isNull();
            verifyNoInteractions(redissonClient, loader);
        }

        @Test
        @DisplayName("拿锁后二次查询仍未命中时加载并以调用方 TTL 回填")
        void shouldFillCacheWithRequestedTtlWhenBothReadsMiss() throws InterruptedException {
            acquireMutex();
            when(loader.get()).thenReturn("db-product");

            assertThat(getWithMutex()).isEqualTo("db-product");

            var order = inOrder(valueOps, redissonClient, rLock, loader);
            order.verify(valueOps).get(CACHE_KEY);
            order.verify(redissonClient).getLock(MUTEX_KEY);
            order.verify(rLock).tryLock(3, 10, TimeUnit.SECONDS);
            order.verify(valueOps).get(CACHE_KEY);
            order.verify(loader).get();
            order.verify(valueOps).set(CACHE_KEY, "db-product", CACHE_TTL);
            order.verify(rLock).unlock();
        }

        @Test
        @DisplayName("加载器返回空值时以五分钟 TTL 写入占位符并释放锁")
        void shouldFillCacheWithPlaceholderWhenLoaderReturnsNull() throws InterruptedException {
            acquireMutex();

            assertThat(getWithMutex()).isNull();
            verify(loader).get();
            verify(valueOps).set(CACHE_KEY, NULL_PLACEHOLDER, Duration.ofMinutes(5));
            verify(rLock).unlock();
        }

        @ParameterizedTest
        @ValueSource(strings = {"cached-product", NULL_PLACEHOLDER})
        @DisplayName("拿锁后二次查询发现其他请求已经回填时跳过加载器并释放锁")
        void shouldSkipLoaderWhenSecondReadUnderMutexHits(String cached) throws InterruptedException {
            acquireMutex();
            when(valueOps.get(CACHE_KEY)).thenReturn(null, cached);

            assertThat(getWithMutex()).isEqualTo(NULL_PLACEHOLDER.equals(cached) ? null : cached);
            verifyNoInteractions(loader);
            verify(valueOps, never()).set(anyString(), any(), any(Duration.class));
            verify(rLock).unlock();
        }

        @Test
        @DisplayName("拿锁超时后可读取其他请求回填的值")
        void shouldUseRetriedValueWhenMutexTimesOut() throws InterruptedException {
            when(redissonClient.getLock(MUTEX_KEY)).thenReturn(rLock);
            when(rLock.tryLock(3, 10, TimeUnit.SECONDS)).thenReturn(false);
            when(valueOps.get(CACHE_KEY)).thenReturn(null, "cached-product");

            assertThat(getWithMutex()).isEqualTo("cached-product");
            verifyNoInteractions(loader);
            verify(rLock, never()).unlock();
        }

        @ParameterizedTest
        @NullSource
        @ValueSource(strings = NULL_PLACEHOLDER)
        @DisplayName("拿锁超时后重读仍无值时返回空且不执行加载器")
        void shouldReturnNullWhenMutexTimesOutAndRetriedValueIsAbsent(String retried)
                throws InterruptedException {
            when(redissonClient.getLock(MUTEX_KEY)).thenReturn(rLock);
            when(rLock.tryLock(3, 10, TimeUnit.SECONDS)).thenReturn(false);
            when(valueOps.get(CACHE_KEY)).thenReturn(null, retried);

            assertThat(getWithMutex()).isNull();
            var order = inOrder(valueOps, rLock);
            order.verify(valueOps).get(CACHE_KEY);
            order.verify(rLock).tryLock(3, 10, TimeUnit.SECONDS);
            order.verify(valueOps).get(CACHE_KEY);
            verifyNoInteractions(loader);
            verify(rLock, never()).unlock();
        }

        @Test
        @DisplayName("等锁被中断时保留线程中断状态且不解锁")
        void shouldRestoreInterruptWhenWaitingForMutexIsInterrupted() throws InterruptedException {
            when(redissonClient.getLock(MUTEX_KEY)).thenReturn(rLock);
            when(rLock.tryLock(3, 10, TimeUnit.SECONDS)).thenThrow(new InterruptedException());

            try {
                assertThat(getWithMutex()).isNull();
                assertThat(Thread.currentThread().isInterrupted()).isTrue();
            } finally {
                Thread.interrupted();
            }
            verifyNoInteractions(loader);
            verify(valueOps).get(CACHE_KEY);
            verify(rLock, never()).unlock();
        }

        @Test
        @DisplayName("加载器抛出异常时保留原异常并释放锁")
        void shouldReleaseMutexWhenLoaderThrows() throws InterruptedException {
            acquireMutex();
            var failure = new IllegalStateException("loader failed");
            when(loader.get()).thenThrow(failure);

            assertThatThrownBy(this::getWithMutex).isSameAs(failure);
            verify(valueOps, never()).set(anyString(), any(), any(Duration.class));
            verify(rLock).unlock();
        }

        @Test
        @DisplayName("缓存回填抛出异常时保留原异常并释放锁")
        void shouldReleaseMutexWhenCacheWriteThrows() throws InterruptedException {
            acquireMutex();
            var failure = new IllegalStateException("cache write failed");
            when(loader.get()).thenReturn("db-product");
            doThrow(failure).when(valueOps).set(CACHE_KEY, "db-product", CACHE_TTL);

            assertThatThrownBy(this::getWithMutex).isSameAs(failure);
            verify(rLock).unlock();
        }

        private String getWithMutex() {
            return cacheProtectionUtil.getWithMutex(CACHE_KEY, CACHE_TTL, loader, String.class);
        }

        private void acquireMutex() throws InterruptedException {
            when(redissonClient.getLock(MUTEX_KEY)).thenReturn(rLock);
            when(rLock.tryLock(3, 10, TimeUnit.SECONDS)).thenReturn(true);
            when(rLock.isHeldByCurrentThread()).thenReturn(true);
        }
    }

    @Nested
    @DisplayName("jitter")
    class Jitter {

        @Test
        @DisplayName("jitter：使用在Range时应返回时长")
        void jitter_shouldReturnDurationWithinRange() {
            Duration base = Duration.ofSeconds(60);
            double ratio = 0.2;

            Duration result = cacheProtectionUtil.jitter(base, ratio);

            assertNotNull(result);
            // Range: [60s * (1 - 0.2), 60s * (1 + 0.2)] = [48s, 72s]
            assertTrue(result.toMillis() >= Duration.ofSeconds(48).toMillis(),
                    "Duration should be >= 48s but was: " + result);
            assertTrue(result.toMillis() <= Duration.ofSeconds(72).toMillis(),
                    "Duration should be <= 72s but was: " + result);
        }

        @RepeatedTest(20)
        @DisplayName("jitter：应ProduceVariedResults")
        void jitter_shouldProduceVariedResults() {
            Duration base = Duration.ofSeconds(60);
            double ratio = 0.2;
            Set<Long> results = new HashSet<>();

            for (int i = 0; i < 10; i++) {
                results.add(cacheProtectionUtil.jitter(base, ratio).toMillis());
            }

            // With 10 random samples there should be some variety (at least 2 distinct values)
            assertTrue(results.size() >= 2,
                    "Expected at least 2 distinct jitter values, got: " + results.size());
        }

        @Test
        @DisplayName("jitter：应不返回LessThanHalfBase")
        void jitter_shouldNotReturnLessThanHalfBase() {
            Duration base = Duration.ofMinutes(1);

            for (int i = 0; i < 100; i++) {
                Duration result = cacheProtectionUtil.jitter(base, 0.9);
                assertTrue(result.toMillis() >= base.toMillis() / 2,
                        "Duration must be at least base/2 but was: " + result);
            }
        }
    }
}
