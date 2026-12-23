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
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import tools.jackson.databind.ObjectMapper;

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
            when(redisTemplate.execute(eq(OnlineIndexScripts.UPDATE), any(), any(Object[].class))).thenReturn(1L);
            adapter.trackLogin(info(1800L));
            verify(redisTemplate).execute(eq(OnlineIndexScripts.UPDATE), eq(List.of("online:v2:epoch",
                    "online:users:" + JTI, "token:blacklist:" + JTI, "account:online:1", "online:v2:building")),
                    eq("login"), eq("global"), eq("u:1"), eq(JTI), any(), any(), eq("1800"), eq(""));
        }

        @Test
        @DisplayName("会话登记失败必须阻止返回凭据")
        void shouldRejectLoginWhenTrackingFails() {
            when(redisTemplate.execute(eq(OnlineIndexScripts.UPDATE), any(), any(Object[].class)))
                    .thenThrow(new RedisConnectionFailureException("redis down"));
            assertThrows(ServiceException.class, () -> adapter.trackLogin(info(1800L)));
        }
    }

    @Nested
    @DisplayName("在线用户索引")
    class ListOnlineUsers {
        @Test
        @DisplayName("统计、分页中断和残页明确失败，请求路径禁止扫描")
        void shouldRejectPartialResultsWhenRedisFails() {
            when(redisTemplate.execute(eq(OnlineIndexScripts.COUNT), any(), any(Object[].class)))
                    .thenThrow(new RedisConnectionFailureException("redis down"));
            when(redisTemplate.execute(eq(OnlineIndexScripts.PAGE), any(), any(Object[].class)))
                    .thenReturn("[\"2\"]", "[\"1\",\"broken\"]")
                    .thenThrow(new RedisConnectionFailureException("redis down"));
            assertThrows(ServiceException.class, () -> adapter.count("t1"));
            for (int attempt = 0; attempt < 3; attempt++) {
                assertThrows(ServiceException.class, () -> adapter.page("t1", 0, 10));
            }
            verify(redisTemplate, never()).scan(any(ScanOptions.class));
        }

        @Test
        @DisplayName("四次回源阻塞后额外请求快速失败，归还名额后恢复")
        void shouldBoundConcurrentLoadsWhenIndexIsSlow() throws Exception {
            var started = new java.util.concurrent.CountDownLatch(4);
            var finish = new java.util.concurrent.CountDownLatch(1);
            when(redisTemplate.execute(eq(OnlineIndexScripts.COUNT), any(), any(Object[].class))).thenAnswer(call -> {
                started.countDown();
                assertTrue(finish.await(8, TimeUnit.SECONDS));
                return 2L;
            });
            try (var pool = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
                var tasks = java.util.stream.IntStream.range(0, 4)
                        .mapToObj(n -> pool.submit(() -> adapter.count("small"))).toList();
                try {
                    assertTrue(started.await(5, TimeUnit.SECONDS));
                    assertThrows(ServiceException.class, () -> adapter.count("small"));
                    assertThrows(ServiceException.class, () -> adapter.page(null, 0, 1));
                    verify(redisTemplate, never()).execute(eq(OnlineIndexScripts.PAGE), any(), any(Object[].class));
                    // 安全关键路径 listJtisByAccount 与 belongsTo 不受看板读预算挤占
                    when(redisTemplate.execute(eq(OnlineMaintenanceScripts.REVERSE), any(), any(Object[].class)))
                            .thenReturn("[\"0\",\"sorted\",\"jti-safe\"]");
                    assertEquals(List.of("jti-safe"), adapter.listJtisByAccount(7L));
                    when(redisTemplate.opsForValue()).thenReturn(valueOps);
                    when(valueOps.get("online:users:jti-safe")).thenReturn(null);
                    assertFalse(adapter.belongsTo("small", "jti-safe"));
                } finally {
                    finish.countDown();
                }
                for (var task : tasks) {
                    assertEquals(2L, task.get());
                }
            }
            assertEquals(2L, adapter.count("small"));
        }

        @Test
        @DisplayName("索引已就绪时跳过扫描，原件过期或延迟回填不改变当前页")
        void shouldOnlyPublishCompleteRebuildWhenSourceIsValid() {
            var info = info(300);
            var raw = objectMapper.writeValueAsString(info);
            var cursor = stubCursor(List.of("online:users:" + JTI, "online:users:expired"));
            when(redisTemplate.scan(any(ScanOptions.class))).thenReturn(cursor);
            when(redisTemplate.opsForValue()).thenReturn(valueOps);
            when(valueOps.get("online:users:" + JTI)).thenReturn(raw);
            when(redisTemplate.execute(eq(OnlineIndexScripts.BEGIN), any(), any(Object[].class))).thenReturn(1L, 0L);
            when(redisTemplate.execute(eq(OnlineIndexScripts.UPDATE), any(), any(Object[].class))).thenReturn(1L);
            when(redisTemplate.execute(eq(OnlineIndexScripts.FINISH), any(), any(Object[].class))).thenReturn(1L);
            adapter.rebuildIfNeeded();
            adapter.rebuildIfNeeded();
            verify(redisTemplate).scan(any(ScanOptions.class));
            String page = objectMapper.writeValueAsString(List.of("1", raw));
            when(redisTemplate.execute(eq(OnlineIndexScripts.PAGE), any(), any(Object[].class))).thenReturn(page);
            assertEquals(List.of(info), adapter.page(null, 0, 5).users());
            assertThrows(ServiceException.class, () -> adapter.page("other", 0, 5));
            assertFalse(adapter.belongsTo("other", JTI));
            assertFalse(adapter.belongsTo("other", "expired"));
        }

        @Test
        @DisplayName("重建遇到损坏的原件时不得发布新索引且主动释放租约")
        void shouldKeepIndexUnavailableWhenRebuildFails() {
            when(redisTemplate.execute(eq(OnlineIndexScripts.BEGIN), any(), any(Object[].class))).thenReturn(1L);
            var cursor = stubCursor(List.of("online:users:bad"));
            when(redisTemplate.scan(any(ScanOptions.class))).thenReturn(cursor);
            when(redisTemplate.opsForValue()).thenReturn(valueOps);
            when(valueOps.get("online:users:bad")).thenReturn("{not valid json");
            adapter.rebuildIfNeeded();
            verify(redisTemplate, never()).execute(eq(OnlineIndexScripts.FINISH), any(), any(Object[].class));
            verify(redisTemplate).execute(eq(OnlineIndexScripts.RELEASE), eq(List.of(OnlineIndexScripts.LEASE)), any());
        }
    }

    @Nested
    @DisplayName("forceLogout")
    class ForceLogout {
        @Test
        @DisplayName("强退按会话剩余毫秒数撤销，再删除在线记录")
        void shouldRevokeBeforeCleanupWhenSessionExists() {
            String body = objectMapper.writeValueAsString(info(120L));
            when(redisTemplate.opsForValue()).thenReturn(valueOps);
            when(valueOps.get("online:users:" + JTI)).thenReturn(body);
            when(redisTemplate.execute(eq(OnlineIndexScripts.UPDATE), any(), any(Object[].class))).thenReturn(1L);
            when(redisTemplate.execute(eq(OnlineMaintenanceScripts.ACK), any(), any(Object[].class))).thenReturn(1L);
            adapter.forceLogout(JTI);
            var order = org.mockito.Mockito.inOrder(redisTemplate, jdbc);
            order.verify(redisTemplate).execute(eq(OnlineIndexScripts.UPDATE), any(),
                    eq("logout"), eq("global"), eq("u:1"), eq(JTI), any(), eq(body), eq("120"), eq(""));
            order.verify(jdbc).update("DELETE FROM oauth2_authorization WHERE eagle_access_jti = ?", JTI);
            order.verify(redisTemplate).execute(eq(OnlineMaintenanceScripts.ACK), any(), eq(JTI));
        }

        @Test
        @DisplayName("重试强退不覆盖已有撤销期限，缺失在线记录时使用默认期限")
        void shouldPreserveRevocationWhenRetried() {
            when(redisTemplate.opsForValue()).thenReturn(valueOps);
            when(redisTemplate.execute(eq(OnlineIndexScripts.UPDATE), any(), any(Object[].class))).thenReturn(1L);
            when(redisTemplate.execute(eq(OnlineMaintenanceScripts.ACK), any(), any(Object[].class))).thenReturn(1L);
            adapter.forceLogout(JTI);
            verify(redisTemplate).execute(eq(OnlineIndexScripts.UPDATE), any(),
                    eq("logout"), eq("global"), eq(""), eq(JTI), eq(""), eq(""), eq("0"), eq(""));
            verify(jdbc).update("DELETE FROM oauth2_authorization WHERE eagle_access_jti = ?", JTI);
        }

        @Test
        @DisplayName("授权删除失败不确认任务，另一个任务仍可完成")
        void shouldContinueCompensationWhenOneDeleteFails() {
            when(redisTemplate.execute(eq(OnlineMaintenanceScripts.CLAIM), any(), any(Object[].class)))
                    .thenReturn("[2,0,0,\"bad\",\"good\"]");
            when(redisTemplate.opsForValue()).thenReturn(valueOps);
            when(jdbc.update("DELETE FROM oauth2_authorization WHERE eagle_access_jti = ?", "bad"))
                    .thenThrow(new IllegalStateException("db"));
            when(redisTemplate.execute(eq(OnlineMaintenanceScripts.ACK), any(), eq("good"))).thenReturn(1L);
            adapter.retryRevocations();
            verify(redisTemplate, never()).execute(eq(OnlineMaintenanceScripts.ACK), any(), eq("bad"));
            verify(redisTemplate).execute(eq(OnlineMaintenanceScripts.ACK), any(), eq("good"));
        }

        @Test
        @DisplayName("Redis 不可用时强退明确失败")
        void shouldRejectLogoutWhenRedisIsDown() {
            when(redisTemplate.opsForValue())
                    .thenThrow(new RedisConnectionFailureException("redis down"));
            assertThrows(ServiceException.class, () -> adapter.forceLogout(JTI));
            assertThrows(ServiceException.class, () -> new NoOpOnlineUserAdapter().forceLogout(JTI));
            verify(redisTemplate, never()).delete((String) any());
            org.mockito.Mockito.verifyNoInteractions(jdbc);
        }

        @Test
        @DisplayName("写黑名单失败或结果不明时保留在线记录供重试")
        void shouldRetainSessionWhenRevocationIsUnconfirmed() {
            when(redisTemplate.opsForValue()).thenReturn(valueOps);
            when(redisTemplate.execute(eq(OnlineIndexScripts.UPDATE), any(), any(Object[].class)))
                    .thenThrow(new RedisConnectionFailureException("redis down")).thenReturn(null);
            assertThrows(ServiceException.class, () -> adapter.forceLogout(JTI));
            assertThrows(ServiceException.class, () -> adapter.forceLogout(JTI));
            verify(redisTemplate, never()).delete((String) any());
            org.mockito.Mockito.verifyNoInteractions(jdbc);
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
                    .thenThrow(new RedisConnectionFailureException("redis down"))
                    .thenReturn(null);
            assertThrows(ServiceException.class, () -> adapter.isBlacklisted(JTI));
            assertThrows(ServiceException.class, () -> adapter.isBlacklisted(JTI));
            assertThrows(ServiceException.class, () -> new NoOpOnlineUserAdapter().isBlacklisted(JTI));
        }
    }

    @Nested
    @DisplayName("findOnlineAccountIds")
    class FindOnlineAccountIds {
        @Test
        @DisplayName("应返回存在会话的账号 ID 集合")
        void shouldReturnOnlineAccountIds() {
            when(redisTemplate.execute(eq(OnlineIndexScripts.ACCOUNTS), any(), any(Object[].class))).thenReturn("1");

            Set<Long> online = adapter.findOnlineAccountIds(null, Set.of(1L, 2L, 3L));

            assertEquals(Set.of(1L), online);
        }

        @Test
        @DisplayName("批量查询传入非法租户标识应直接抛出 400 DomainException")
        void shouldRejectInvalidTenantWithDomainException() {
            assertThrows(com.eagle.common.exception.DomainException.class,
                    () -> adapter.findOnlineAccountIds("bad tenant!", Set.of(1L)));
        }

        @Test
        @DisplayName("批量查询中断不能返回部分集合")
        void shouldFailWhenRedisIsUnavailable() {
            when(redisTemplate.execute(eq(OnlineIndexScripts.ACCOUNTS), any(), any(Object[].class)))
                    .thenThrow(new RedisConnectionFailureException("redis down"));
            assertThrows(ServiceException.class, () -> adapter.findOnlineAccountIds(null, Set.of(1L, 2L)));
        }
    }
}
