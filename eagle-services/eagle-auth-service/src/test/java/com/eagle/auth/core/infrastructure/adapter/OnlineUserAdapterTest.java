package com.eagle.auth.core.infrastructure.adapter;

import com.eagle.auth.core.domain.port.OnlineUserInfo;
import com.eagle.common.exception.ServiceException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Answers;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OnlineUserAdapterTest {

    private static final String JTI = "jti-abc";

    @Mock
    StringRedisTemplate redisTemplate;
    @Mock
    ValueOperations<String, String> valueOps;
    @Mock
    SetOperations<String, String> setOps;
    @Mock
    org.springframework.jdbc.core.JdbcOperations jdbc;
    @Spy
    ObjectMapper objectMapper = new ObjectMapper();
    @InjectMocks
    OnlineUserAdapter adapter;

    /**
     * Mockito 桩：把固定 keys 列表包装为 Cursor。
     * 用 {@link Answers#CALLS_REAL_METHODS} 让 Iterator 的 {@code forEachRemaining} 默认方法
     * 真正调用 {@code hasNext} / {@code next}，否则 mock 默认会把所有方法（包括默认方法）返回空值。
     */
    @SuppressWarnings("unchecked")
    private static Cursor<String> stubCursor(List<String> keys) {
        Iterator<String> it = keys.iterator();
        Cursor<String> cursor = mock(Cursor.class, Answers.CALLS_REAL_METHODS);
        when(cursor.hasNext()).thenAnswer(inv -> it.hasNext());
        when(cursor.next()).thenAnswer(inv -> it.next());
        return cursor;
    }

    private OnlineUserInfo info(long expiresIn) {
        return new OnlineUserInfo(JTI, 1L, "alice", "127.0.0.1",
                LocalDateTime.now(), LocalDateTime.now(),
                "Chrome", "macOS", expiresIn);
    }

    @Nested
    @DisplayName("trackLogin")
    class TrackLogin {
        @Test
        @DisplayName("应设置")
        void shouldSet() {
            when(redisTemplate.opsForValue()).thenReturn(valueOps);
            when(redisTemplate.opsForSet()).thenReturn(setOps);
            adapter.trackLogin(info(1800L));
            verify(setOps).add("account:online:1", JTI);
            verify(valueOps).set(eq("online:users:" + JTI), any(String.class),
                    eq(Duration.ofSeconds(1800L)));
        }

        @Test
        @DisplayName("会话登记失败必须阻止返回凭据")
        void shouldRejectLoginWhenTrackingFails() {
            when(redisTemplate.opsForValue())
                    .thenThrow(new RedisConnectionFailureException("redis down"));
            assertThrows(ServiceException.class, () -> adapter.trackLogin(info(1800L)));
        }
    }

    @Nested
    @DisplayName("listOnlineUsers")
    class ListOnlineUsers {
        @Test
        @DisplayName("Redis失败时应返回空")
        void shouldReturnEmptyOnRedisFailure() {
            when(redisTemplate.scan(any(ScanOptions.class)))
                    .thenThrow(new RedisConnectionFailureException("redis down"));
            List<OnlineUserInfo> result = adapter.listOnlineUsers();
            assertTrue(result.isEmpty());
        }

        @Test
        @DisplayName("应跳过Malformed")
        @SuppressWarnings("unchecked")
        void shouldSkipMalformed() {
            // 2 keys: one good JSON, one malformed
            Cursor<String> cursor = stubCursor(List.of("online:users:good", "online:users:bad"));
            when(redisTemplate.scan(any(ScanOptions.class))).thenReturn(cursor);
            when(redisTemplate.opsForValue()).thenReturn(valueOps);
            String good = "{\"tokenId\":\"jti-1\",\"userId\":1,\"username\":\"alice\","
                    + "\"ip\":\"127.0.0.1\",\"loginTime\":\"2026-05-16T10:00:00\","
                    + "\"lastActiveTime\":\"2026-05-16T11:00:00\","
                    + "\"browser\":\"Chrome\",\"os\":\"macOS\",\"expiresIn\":3600}";
            when(valueOps.get("online:users:good")).thenReturn(good);
            when(valueOps.get("online:users:bad")).thenReturn("{not valid json");

            List<OnlineUserInfo> result = adapter.listOnlineUsers();
            assertEquals(1, result.size());
            assertEquals("jti-1", result.get(0).tokenId());
        }
    }

    @Nested
    @DisplayName("forceLogout")
    class ForceLogout {
        @Test
        @DisplayName("强退按会话剩余毫秒数撤销，再删除在线记录")
        void shouldRevokeBeforeCleanupWhenSessionExists() {
            when(redisTemplate.getExpire("online:users:" + JTI, TimeUnit.MILLISECONDS)).thenReturn(120001L);
            when(redisTemplate.opsForValue()).thenReturn(valueOps);
            when(valueOps.setIfAbsent(any(), any(), any(Duration.class))).thenReturn(true);
            adapter.forceLogout(JTI);
            var order = org.mockito.Mockito.inOrder(valueOps, redisTemplate);
            order.verify(valueOps).setIfAbsent("token:blacklist:" + JTI, "1", Duration.ofMillis(120001));
            order.verify(redisTemplate).delete("online:users:" + JTI);
        }

        @Test
        @DisplayName("重试强退不覆盖已有撤销期限，缺失在线记录时使用默认期限")
        void shouldPreserveRevocationWhenRetried() {
            when(redisTemplate.getExpire("online:users:" + JTI, TimeUnit.MILLISECONDS)).thenReturn(-1L);
            when(redisTemplate.opsForValue()).thenReturn(valueOps);
            when(valueOps.setIfAbsent(any(), any(), any(Duration.class))).thenReturn(false);
            adapter.forceLogout(JTI);
            verify(valueOps).setIfAbsent(any(), any(), eq(Duration.ofSeconds(3600L)));
            verify(jdbc).update("DELETE FROM oauth2_authorization WHERE eagle_access_jti = ?", JTI);
            verify(redisTemplate).delete("online:users:" + JTI);
        }

        @Test
        @DisplayName("Redis 不可用时强退明确失败")
        void shouldRejectLogoutWhenRedisIsDown() {
            when(redisTemplate.getExpire(any(), any()))
                    .thenThrow(new RedisConnectionFailureException("redis down"));
            assertThrows(ServiceException.class, () -> adapter.forceLogout(JTI));
            assertThrows(ServiceException.class, () -> new NoOpOnlineUserAdapter().forceLogout(JTI));
            verify(redisTemplate, never()).delete((String) any());
        }

        @Test
        @DisplayName("写黑名单失败或结果不明时保留在线记录供重试")
        void shouldRetainSessionWhenRevocationIsUnconfirmed() {
            when(redisTemplate.opsForValue()).thenReturn(valueOps);
            when(valueOps.setIfAbsent(any(), any(), any(Duration.class)))
                    .thenThrow(new RedisConnectionFailureException("redis down")).thenReturn(null);
            assertThrows(ServiceException.class, () -> adapter.forceLogout(JTI));
            assertThrows(ServiceException.class, () -> adapter.forceLogout(JTI));
            verify(redisTemplate, never()).delete((String) any());
        }
    }

    // ---- helpers ----

    @Nested
    @DisplayName("isBlacklisted")
    class IsBlacklisted {
        @Test
        @DisplayName("应返回true")
        void shouldReturnTrue() {
            when(redisTemplate.hasKey("token:blacklist:" + JTI)).thenReturn(true);
            assertTrue(adapter.isBlacklisted(JTI));
        }

        @Test
        @DisplayName("应返回false")
        void shouldReturnFalse() {
            when(redisTemplate.hasKey("token:blacklist:" + JTI)).thenReturn(false);
            assertFalse(adapter.isBlacklisted(JTI));
        }

        @Test
        @DisplayName("无法确认撤销状态时拒绝认证")
        void shouldFailClosedWhenBlacklistUnavailable() {
            when(redisTemplate.hasKey(any(String.class)))
                    .thenThrow(new RedisConnectionFailureException("redis down"));
            assertThrows(ServiceException.class, () -> adapter.isBlacklisted(JTI));
        }
    }

    @Nested
    @DisplayName("findOnlineAccountIds")
    class FindOnlineAccountIds {
        @Test
        @DisplayName("应返回存在会话的账号 ID 集合")
        void shouldReturnOnlineAccountIds() {
            when(redisTemplate.opsForSet()).thenReturn(setOps);
            when(setOps.size("account:online:1")).thenReturn(2L);
            when(setOps.size("account:online:2")).thenReturn(0L);
            when(setOps.size("account:online:3")).thenReturn(null);

            Set<Long> online = adapter.findOnlineAccountIds(Set.of(1L, 2L, 3L));

            assertEquals(Set.of(1L), online);
        }

        @Test
        @DisplayName("Redis失败时应降级返回空集合")
        void shouldReturnEmptyOnRedisFailure() {
            when(redisTemplate.opsForSet())
                    .thenThrow(new RedisConnectionFailureException("redis down"));

            Set<Long> online = adapter.findOnlineAccountIds(Set.of(1L, 2L));

            assertTrue(online.isEmpty());
        }
    }
}
