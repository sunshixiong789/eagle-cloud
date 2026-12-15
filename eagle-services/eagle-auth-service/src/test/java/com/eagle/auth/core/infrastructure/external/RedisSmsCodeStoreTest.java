package com.eagle.auth.core.infrastructure.external;

import com.eagle.common.exception.ServiceException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RedisSmsCodeStoreTest {
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final RedisSmsCodeStore store = new RedisSmsCodeStore(redis);

    @Test
    @DisplayName("发送、取消和校验只传递摘要与发送标识，使用同一组键")
    void shouldUseSharedKeysWhenAttemptIsCancelledOrConsumed() {
        when(redis.execute(org.mockito.ArgumentMatchers.<RedisScript<Long>>any(), anyList(), any(Object[].class)))
                .thenAnswer(call -> {
                    var keys = (java.util.List<?>) call.getArgument(1);
                    assertThat(keys.toString()).doesNotContain("13800138000");
                    assertThat(keys.get(0).toString().replace(":rate", ":code")).isEqualTo(keys.get(1));
                    assertThat((Object[]) call.getRawArguments()[2]).doesNotContain("123456", "13800138000");
                    return 1L;
                });
        assertThat(store.reserve("13800138000", "123456", "attempt")).isTrue();
        store.cancel("13800138000", "attempt");
        assertThat(store.consume("13800138000", "123456")).isTrue();
    }

    @Test
    @DisplayName("共享存储不可用或无结果时拒绝发送和验证")
    void shouldRejectWhenRedisCannotConfirmResult() {
        when(redis.execute(org.mockito.ArgumentMatchers.<RedisScript<Long>>any(), anyList(), any(Object[].class)))
                .thenThrow(new RedisConnectionFailureException("offline")).thenReturn(null);
        assertThatThrownBy(() -> store.reserve("13800138000", "123456", "attempt"))
                .isInstanceOf(ServiceException.class).hasCauseInstanceOf(RedisConnectionFailureException.class);
        assertThatThrownBy(() -> store.consume("13800138000", "123456")).isInstanceOf(ServiceException.class);
    }
}
