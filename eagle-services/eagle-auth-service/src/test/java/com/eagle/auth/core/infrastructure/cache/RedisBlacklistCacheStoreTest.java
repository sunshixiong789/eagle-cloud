package com.eagle.auth.core.infrastructure.cache;

import com.eagle.auth.core.domain.model.enums.BlacklistType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link RedisBlacklistCacheStore} 单元测试。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("RedisBlacklistCacheStore")
class RedisBlacklistCacheStoreTest {

    @Mock
    private StringRedisTemplate redisTemplate;

    @Mock
    private SetOperations<String, String> setOperations;

    private RedisBlacklistCacheStore store;

    @BeforeEach
    void setUp() {
        when(redisTemplate.opsForSet()).thenReturn(setOperations);
        store = new RedisBlacklistCacheStore(redisTemplate);
    }

    @Test
    @DisplayName("add 正常写入对应类型 Set")
    void shouldAddMemberToRedisSet() {
        store.add(BlacklistType.IP, "10.0.0.5");

        verify(setOperations).add("auth:blacklist:IP", "10.0.0.5");
    }

    @Test
    @DisplayName("add 遇 Redis 异常时吞并告警不抛出")
    void shouldSwallowExceptionOnAdd() {
        when(setOperations.add("auth:blacklist:IP", "10.0.0.5"))
                .thenThrow(new RedisConnectionFailureException("redis down"));

        assertThatCode(() -> store.add(BlacklistType.IP, "10.0.0.5"))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("remove 正常从对应类型 Set 移除")
    void shouldRemoveMemberFromRedisSet() {
        store.remove(BlacklistType.ACCOUNT_ID, "1001");

        verify(setOperations).remove("auth:blacklist:ACCOUNT_ID", "1001");
    }

    @Test
    @DisplayName("remove 遇 Redis 异常时吞并告警不抛出")
    void shouldSwallowExceptionOnRemove() {
        when(setOperations.remove("auth:blacklist:ACCOUNT_ID", "1001"))
                .thenThrow(new RedisConnectionFailureException("redis down"));

        assertThatCode(() -> store.remove(BlacklistType.ACCOUNT_ID, "1001"))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("isMember 正确映射 true / false / null 与异常降级")
    void shouldCheckMembershipAndFallbackOnError() {
        when(setOperations.isMember("auth:blacklist:IP", "1.1.1.1")).thenReturn(Boolean.TRUE);
        when(setOperations.isMember("auth:blacklist:IP", "2.2.2.2")).thenReturn(Boolean.FALSE);
        when(setOperations.isMember("auth:blacklist:IP", "3.3.3.3")).thenReturn(null);
        when(setOperations.isMember("auth:blacklist:IP", "4.4.4.4"))
                .thenThrow(new RedisConnectionFailureException("redis down"));

        assertThat(store.isMember(BlacklistType.IP, "1.1.1.1")).isTrue();
        assertThat(store.isMember(BlacklistType.IP, "2.2.2.2")).isFalse();
        assertThat(store.isMember(BlacklistType.IP, "3.3.3.3")).isFalse();
        assertThat(store.isMember(BlacklistType.IP, "4.4.4.4")).isFalse();
    }
}
