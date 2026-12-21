package com.eagle.auth.core.infrastructure.cache;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.slf4j.LoggerFactory;
import com.eagle.auth.core.domain.model.enums.BlacklistType;
import com.eagle.auth.core.domain.port.BlacklistCacheStore.Membership;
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
    @DisplayName("黑名单 Redis 降级日志不带原值与供应商异常正文")
    void shouldOmitValuesAndCausesWhenRedisFails() {
        Logger logger = (Logger) LoggerFactory.getLogger(RedisBlacklistCacheStore.class);
        var capture = new ListAppender<ILoggingEvent>();
        capture.start();
        logger.addAppender(capture);
        try {
            String value = "privacy-check@example.invalid";
            var failure = new RedisConnectionFailureException(value + " token-marker");
            when(setOperations.add("auth:blacklist:EMAIL", value)).thenThrow(failure);
            when(setOperations.remove("auth:blacklist:EMAIL", value)).thenThrow(failure);
            when(setOperations.isMember("auth:blacklist:EMAIL", value)).thenThrow(failure);
            store.add(BlacklistType.EMAIL, value);
            store.remove(BlacklistType.EMAIL, value);
            assertThat(store.membership(BlacklistType.EMAIL, value)).isEqualTo(Membership.UNKNOWN);
            assertThat(capture.list).hasSize(3).allSatisfy(entry -> {
                assertThat(entry.getFormattedMessage()).contains("EMAIL", "RedisConnectionFailureException")
                        .doesNotContain(value, "token-marker");
                assertThat(entry.getThrowableProxy()).isNull();
            });
        } finally {
            logger.detachAppender(capture);
            capture.stop();
        }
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
    @DisplayName("区分集合命中、未命中与空结果或读取异常")
    void shouldCheckMembershipAndFallbackOnError() {
        when(setOperations.isMember("auth:blacklist:IP", "1.1.1.1")).thenReturn(Boolean.TRUE);
        when(setOperations.isMember("auth:blacklist:IP", "2.2.2.2")).thenReturn(Boolean.FALSE);
        when(setOperations.isMember("auth:blacklist:IP", "3.3.3.3")).thenReturn(null);
        when(setOperations.isMember("auth:blacklist:IP", "4.4.4.4"))
                .thenThrow(new RedisConnectionFailureException("redis down"));

        assertThat(store.membership(BlacklistType.IP, "1.1.1.1")).isEqualTo(Membership.PRESENT);
        assertThat(store.membership(BlacklistType.IP, "2.2.2.2")).isEqualTo(Membership.ABSENT);
        assertThat(store.membership(BlacklistType.IP, "3.3.3.3")).isEqualTo(Membership.UNKNOWN);
        assertThat(store.membership(BlacklistType.IP, "4.4.4.4")).isEqualTo(Membership.UNKNOWN);
    }
}
