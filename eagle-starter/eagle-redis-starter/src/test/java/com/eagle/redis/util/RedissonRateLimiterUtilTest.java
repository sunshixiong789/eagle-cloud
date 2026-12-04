package com.eagle.redis.util;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.redisson.api.RRateLimiter;
import org.redisson.api.RateType;
import org.redisson.api.RedissonClient;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("Redisson 令牌桶限流")
class RedissonRateLimiterUtilTest {

    private static final String KEY = "sample:rate-limit";
    private static final Duration INTERVAL = Duration.ofMillis(750);

    @Mock
    private RedissonClient client;
    @Mock
    private RRateLimiter rateLimiter;

    private RedissonRateLimiterUtil limiter;

    @BeforeEach
    void setUp() {
        when(client.getRateLimiter(KEY)).thenReturn(rateLimiter);
        limiter = new RedissonRateLimiterUtil(client);
    }

    @Test
    @DisplayName("首次调用初始化全局限流器后申请一个令牌")
    void shouldAcquireOneOverallPermitWhenInvokedWithDefaultOptions() {
        when(rateLimiter.trySetRate(RateType.OVERALL, 10L, INTERVAL)).thenReturn(true);
        when(rateLimiter.tryAcquire(1L)).thenReturn(true);

        assertThat(limiter.tryAcquire(KEY, 10L, INTERVAL)).isTrue();

        var order = inOrder(client, rateLimiter);
        order.verify(client).getRateLimiter(KEY);
        order.verify(rateLimiter).trySetRate(RateType.OVERALL, 10L, INTERVAL);
        order.verify(rateLimiter).tryAcquire(1L);
    }

    @Test
    @DisplayName("限流器已存在时继续用其申请指定数量的全局令牌")
    void shouldAcquireRequestedOverallPermitsWhenRateAlreadyExists() {
        when(rateLimiter.trySetRate(RateType.OVERALL, 10L, INTERVAL)).thenReturn(false);
        when(rateLimiter.tryAcquire(3L)).thenReturn(true);

        assertThat(limiter.tryAcquire(KEY, 10L, INTERVAL, 3L)).isTrue();

        var order = inOrder(rateLimiter);
        order.verify(rateLimiter).trySetRate(RateType.OVERALL, 10L, INTERVAL);
        order.verify(rateLimiter).tryAcquire(3L);
    }

    @Test
    @DisplayName("单客户端模式按实际配额结果拒绝多令牌申请")
    void shouldReturnFalseWhenClientRateIsExhausted() {
        when(rateLimiter.trySetRate(RateType.PER_CLIENT, 10L, INTERVAL)).thenReturn(false);
        when(rateLimiter.tryAcquire(4L)).thenReturn(false);

        assertThat(limiter.tryAcquire(KEY, 10L, INTERVAL, RateType.PER_CLIENT, 4L)).isFalse();

        var order = inOrder(rateLimiter);
        order.verify(rateLimiter).trySetRate(RateType.PER_CLIENT, 10L, INTERVAL);
        order.verify(rateLimiter).tryAcquire(4L);
    }

    @Test
    @DisplayName("限流器尚未创建时以 -1 区分配额耗尽")
    void shouldReturnMinusOneWhenRateLimiterDoesNotExist() {
        assertThat(limiter.availablePermits(KEY)).isEqualTo(-1L);

        verify(rateLimiter).isExists();
        verify(rateLimiter, never()).availablePermits();
    }

    @Test
    @DisplayName("限流器存在时保留实际剩余配额，包括零")
    void shouldReturnRemainingPermitsWhenRateLimiterExists() {
        when(rateLimiter.isExists()).thenReturn(true);
        when(rateLimiter.availablePermits()).thenReturn(2L, 0L);

        assertThat(limiter.availablePermits(KEY)).isEqualTo(2L);
        assertThat(limiter.availablePermits(KEY)).isZero();
    }

    @Test
    @DisplayName("重置配置时可删除指定限流器")
    void shouldDeleteRateLimiterWhenResetIsRequested() {
        limiter.delete(KEY);

        verify(rateLimiter).delete();
    }
}
