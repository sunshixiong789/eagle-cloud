package com.eagle.redis.util;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link RedisRateLimiter} 单元测试。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("RedisRateLimiter 令牌桶与滑动窗口")
class RedisRateLimiterTest {

    @Mock
    private StringRedisTemplate stringRedisTemplate;

    @SuppressWarnings("unchecked")
    @Test
    @DisplayName("令牌桶 tryAcquire 按 rate_limit: 前缀执行 Lua 脚本，返回 1 允许、0 或 null 拒绝")
    void shouldHandleTokenBucketAcquire() {
        RedisRateLimiter limiter = new RedisRateLimiter(stringRedisTemplate);
        when(stringRedisTemplate.execute(any(RedisScript.class), eq(List.of("rate_limit:login:ip")),
                eq("10"), eq("5.0"), anyString()))
                .thenReturn(1L, 0L, null);

        assertThat(limiter.tryAcquire("login:ip", 10, 5.0)).isTrue();
        assertThat(limiter.tryAcquire("login:ip", 10, 5.0)).isFalse();
        assertThat(limiter.tryAcquire("login:ip", 10, 5.0)).isFalse();
    }

    @SuppressWarnings("unchecked")
    @Test
    @DisplayName("滑动窗口 tryAcquireWindow 按 rate_limit:window: 前缀传参毫秒窗口与唯一 UUID")
    void shouldHandleSlidingWindowAcquire() {
        RedisRateLimiter limiter = new RedisRateLimiter(stringRedisTemplate);
        when(stringRedisTemplate.execute(any(RedisScript.class), eq(List.of("rate_limit:window:sms:138")),
                eq("3"), eq("60000"), anyString(), anyString()))
                .thenReturn(1L, 0L);

        assertThat(limiter.tryAcquireWindow("sms:138", 3, Duration.ofMinutes(1))).isTrue();
        assertThat(limiter.tryAcquireWindow("sms:138", 3, Duration.ofMinutes(1))).isFalse();

        ArgumentCaptor<String> memberCaptor = ArgumentCaptor.forClass(String.class);
        verify(stringRedisTemplate, org.mockito.Mockito.times(2))
                .execute(any(RedisScript.class), eq(List.of("rate_limit:window:sms:138")),
                        eq("3"), eq("60000"), anyString(), memberCaptor.capture());
        assertThat(memberCaptor.getAllValues()).hasSize(2).doesNotHaveDuplicates();
    }
}
