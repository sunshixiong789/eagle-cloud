package com.eagle.auth.core.infrastructure.external;

import com.eagle.auth.core.domain.port.OnlineUserInfo;
import com.eagle.auth.core.infrastructure.adapter.OnlineUserAdapter;
import com.eagle.common.exception.ServiceException;
import com.sun.management.ThreadMXBean;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;

import java.lang.management.ManagementFactory;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Set;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

/** 在独占实例内固定小租户，扩大无关租户，并记录请求线程分配与 Redis 端增量。 */
final class SessionIndexProbe {
    private static final int SAMPLES = 100;

    static void verify(OnlineUserAdapter sessions, StringRedisTemplate template, GenericContainer<?> redis)
            throws Exception {
        sessions.trackLogin(info("old", 1, "small", 600));
        sessions.rebuildIfNeeded();
        sessions.trackLogin(info("new", 1, "small", 120));
        sessions.trackLogin(info("switched", 1, "other", 600));
        assertThat(sessions.count(null)).isOne();
        assertThat(sessions.count("small")).isOne();
        assertThat(sessions.page("small", 0, 5).users().getFirst().tokenId()).isEqualTo("new");
        assertThat(sessions.belongsTo("small", "switched")).isFalse();
        assertThat(sessions.belongsTo("other", "switched")).isTrue();
        sessions.forceLogout("new");
        assertThat(sessions.page("small", 0, 1).users().getFirst().tokenId()).isEqualTo("old");
        sessions.forceLogout("switched");
        assertThat(sessions.count("other")).isZero();
        sessions.trackLogin(info("expired", 5, "small", 1));
        await().atMost(Duration.ofSeconds(5)).until(() -> sessions.count("small") == 1);
        sessions.trackLogin(info("second", 2, "small", 600));
        assertThat(sessions.findOnlineAccountIds(null, Set.of(1L, 2L, 5L))).isEqualTo(Set.of(1L, 2L));
        assertThat(sessions.findOnlineAccountIds("other", Set.of(1L, 2L))).isEmpty();
        assertThat(sessions.findOnlineAccountIds("small", Set.of(1L, 2L))).containsExactlyInAnyOrder(1L, 2L);
        template.delete("online:v2:ready");
        assertThatThrownBy(() -> sessions.count("small")).isInstanceOf(ServiceException.class);
        sessions.rebuildIfNeeded();
        assertThat(sessions.page("small", 0, 1).users()).isNotEqualTo(sessions.page("small", 1, 1).users());
        assertThat(sessions.page("small", 2, 1).users()).isEmpty();
        // 单账号写入超过 100 个活跃会话时 tokens ZSET 须严格裁剪到 100 以内，防止分页扇出放大。
        for (int k = 1; k <= 105; k++) {
            sessions.trackLogin(info("cap-" + k, 9999, "cap", 300));
        }
        String gen = template.opsForValue().get("online:v2:ready");
        assertThat(template.opsForZSet().size("online:v2:" + gen + ":u:9999")).isLessThanOrEqualTo(100L);
        assertThat(sessions.page("cap", 0, 10).users()).hasSize(1);
        for (int k = 1; k <= 105; k++) {
            sessions.forceLogout("cap-" + k);
        }
        assertThat(sessions.count("cap")).isZero();
        for (int n = 1; n <= 1000; n++) {
            sessions.trackLogin(info("noise-" + n, 100 + n, "noise", 600));
            if (n == 10 || n == 1000) {
                assertThat(sessions.count(null)).isEqualTo(n + 2);
                assertThat(sessions.page(null, 1, 5).users()).hasSize(5);
                assertThat(sessions.count("small")).isEqualTo(2);
                assertThat(sessions.page("small", 0, 10).users()).hasSize(2);
                measure(redis, n, "count", () -> sessions.count("small"));
                measure(redis, n, "page", () -> sessions.page("small", 0, 10));
            }
        }
    }

    static OnlineUserInfo info(String token, long id, String tenant, int ttl) {
        var now = LocalDateTime.now();
        return new OnlineUserInfo(token, id, "test", "127.0.0.1", now, now, "browser", "os", ttl, tenant);
    }

    private static void measure(GenericContainer<?> redis, int noise, String kind, Supplier<?> query) throws Exception {
        var threads = ManagementFactory.getPlatformMXBean(ThreadMXBean.class);
        long[] us = new long[SAMPLES];
        for (int i = 0; i < 20; i++) {
            query.get();
        }
        var start = stats(redis);
        long before = threads.getCurrentThreadAllocatedBytes();
        for (int i = 0; i < SAMPLES; i++) {
            long t = System.nanoTime();
            query.get();
            us[i] = (System.nanoTime() - t) / 1000;
        }
        long heap = threads.getCurrentThreadAllocatedBytes() - before;
        var end = stats(redis);
        Arrays.sort(us);
        assertThat(heap).isPositive();
        assertThat(end[0] - start[0]).isLessThan(30L * SAMPLES);
        assertThat(end[1] - start[1]).isLessThan(2048L * SAMPLES);
        System.out.printf("T19 noise=%d kind=%s samples=%d commands=%d bytes=%d heap=%d p95us=%d p99us=%d%n",
                noise, kind, SAMPLES, end[0]-start[0], end[1]-start[1], heap, us[94], us[98]);
    }

    static long[] stats(GenericContainer<?> redis) throws Exception {
        String raw = redis.execInContainer("redis-cli", "--raw", "INFO", "stats").getStdout();
        return new long[]{metric(raw, "total_commands_processed"), metric(raw, "total_net_output_bytes")};
    }

    private static long metric(String raw, String name) {
        String field = raw.lines().filter(s -> s.startsWith(name + ":")).findFirst().orElseThrow();
        return Long.parseLong(field.substring(name.length() + 1));
    }
}
