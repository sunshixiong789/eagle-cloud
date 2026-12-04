package com.eagle.redis.util;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.redisson.api.RAtomicLong;
import org.redisson.api.RedissonClient;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("Redisson 原子计数")
class RedissonAtomicUtilTest {

    private static final String KEY = "counter:sample";
    private static final Duration TTL = Duration.ofMinutes(5);

    @Mock
    RedissonClient client;
    @Mock
    RAtomicLong counter;

    private RedissonAtomicUtil atomic;

    @BeforeEach
    void setUp() {
        when(client.getAtomicLong(KEY)).thenReturn(counter);
        atomic = new RedissonAtomicUtil(client);
    }

    @Test
    @DisplayName("首次初始化先写入初值，再设置有效期")
    void shouldSetInitialValueAndTtlWhenCounterIsMissing() {
        atomic.initIfAbsent(KEY, 10, TTL);

        var order = inOrder(counter);
        order.verify(counter).isExists();
        order.verify(counter).set(10);
        order.verify(counter).expire(TTL);
    }

    @Test
    @DisplayName("首次初始化未指定有效期时只写入初值")
    void shouldOnlySetInitialValueWhenTtlIsAbsent() {
        atomic.initIfAbsent(KEY, 10, null);

        verify(counter).set(10);
        verify(counter, never()).expire(any(Duration.class));
    }

    @Test
    @DisplayName("重复初始化保留原值和有效期")
    void shouldKeepValueAndTtlWhenCounterAlreadyExists() {
        when(counter.isExists()).thenReturn(true);

        atomic.initIfAbsent(KEY, 10, TTL);

        verify(counter, never()).set(anyLong());
        verify(counter, never()).expire(any(Duration.class));
    }

    @Test
    @DisplayName("并发修改使 CAS 失败后重新读取，并允许扣减到零")
    void shouldRetryWithFreshValueWhenCompareAndSetLosesRace() {
        when(counter.get()).thenReturn(8L, 5L, 0L);
        when(counter.compareAndSet(8, 3)).thenReturn(false);
        when(counter.compareAndSet(5, 0)).thenReturn(true);

        assertThat(atomic.decrementIfSufficient(KEY, 5)).isTrue();

        var order = inOrder(counter);
        order.verify(counter).get();
        order.verify(counter).compareAndSet(8, 3);
        order.verify(counter).get();
        order.verify(counter).compareAndSet(5, 0);
    }

    @Test
    @DisplayName("并发扣减导致余额不足后停止尝试更新")
    void shouldStopWhenConcurrentUpdateLeavesInsufficientValue() {
        when(counter.get()).thenReturn(8L, 4L);
        when(counter.compareAndSet(8, 3)).thenReturn(false);

        assertThat(atomic.decrementIfSufficient(KEY, 5)).isFalse();

        verify(counter).compareAndSet(8, 3);
        verify(counter, never()).compareAndSet(4, -1);
    }
}
