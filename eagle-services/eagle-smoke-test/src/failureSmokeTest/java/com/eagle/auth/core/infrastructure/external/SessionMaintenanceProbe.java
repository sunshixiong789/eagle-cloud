package com.eagle.auth.core.infrastructure.external;

import com.eagle.auth.core.domain.port.OnlineUserInfo;
import com.eagle.auth.core.infrastructure.adapter.OnlineUserAdapter;
import com.eagle.common.exception.ServiceException;
import org.jspecify.annotations.Nullable;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.GenericContainer;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static com.eagle.auth.core.infrastructure.external.SessionIndexProbe.info;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

/** 在独占容器中穿插旧写入、撤销和重建，断言 Redis 与授权表分别提交后的恢复结果。 */
final class SessionMaintenanceProbe {
    private static final String PENDING = "online:revoke:pending";
    private static final String READY = "online:v2:ready";
    private static final String GROUP = "rolling";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    static void verify(OnlineUserAdapter sessions, StringRedisTemplate redis, JdbcTemplate jdbc,
                       GenericContainer<?> container) throws Exception {
        takeover(sessions, redis, jdbc);
        revocation(sessions, redis, jdbc);
        rolling(sessions, redis, jdbc, container);
        assertThat(sessions.count(null)).isZero();
    }

    private static void takeover(OnlineUserAdapter sessions, StringRedisTemplate redis, JdbcTemplate jdbc) {
        legacy(redis, "before", 81);
        assertThat(sessions.listJtisByAccount(81L)).containsExactly("before");
        sessions.rebuildIfNeeded();
        legacy(redis, "after", 82);
        await().atMost(Duration.ofSeconds(12)).untilAsserted(() -> {
            sessions.auditSessions();
            assertThat(sessions.count(GROUP)).isEqualTo(2);
        });
        String key = "online:v2:" + redis.opsForValue().get(READY) + ":tenant:" + GROUP;
        redis.delete(key);
        assertThatThrownBy(() -> sessions.count(GROUP)).isInstanceOf(ServiceException.class);
        assertThat(redis.hasKey("online:v3:damage")).isTrue();
        redis.opsForValue().set("online:users:broken", "invalid", Duration.ofMinutes(1));
        sessions.rebuildIfNeeded();
        assertThat(redis.hasKey(READY)).isFalse();
        assertThat(redis.hasKey("online:v2:building")).isFalse();
        assertThatThrownBy(() -> sessions.page(null, 0, 10)).isInstanceOf(ServiceException.class);
        redis.delete("online:users:broken");
        var concurrent = new StringRedisTemplate(redis.getRequiredConnectionFactory()) {
            @Override
            public Cursor<String> scan(ScanOptions options) {
                var cursor = super.scan(options);
                sessions.trackLogin(info("concurrent", 83, GROUP, 300));
                sessions.forceLogout("before");
                return cursor;
            }
        };
        new OnlineUserAdapter(concurrent, JSON, jdbc).rebuildIfNeeded();
        assertThat(sessions.isBlacklisted("before")).isTrue();
        for (String tenant : new String[]{null, GROUP}) {
            assertThat(sessions.count(tenant)).isEqualTo(2);
            assertThat(sessions.page(tenant, 0, 10).users()).extracting(OnlineUserInfo::tokenId)
                    .containsExactlyInAnyOrder("after", "concurrent");
        }
        assertThat(redis.opsForZSet().score("online:deadline:u:82", "after"))
                .isEqualTo((double) redis.execute(new org.springframework.data.redis.core.script.DefaultRedisScript<>(
                        "return redis.call('pexpiretime',KEYS[1])", Long.class), java.util.List.of("online:users:after")));
        sessions.forceLogout("after");
        sessions.forceLogout("concurrent");
        System.out.println("U08 legacy=2 missingIndex=unknown aborted=1 retry=1 interleavedLogin=1 revokedAbsent=true");
    }

    private static void legacy(StringRedisTemplate redis, String token, long account) {
        redis.opsForValue().set("online:users:" + token, JSON.writeValueAsString(info(token, account, GROUP, 300)),
                Duration.ofSeconds(300));
        redis.opsForSet().add("account:online:" + account, token);
    }

    private static void revocation(OnlineUserAdapter sessions, StringRedisTemplate redis, JdbcTemplate jdbc) {
        sessions.trackLogin(info("other", 84, GROUP, 300));
        sessions.trackLogin(info("survivor", 85, GROUP, 300));
        var victim = info("victim", 85, GROUP, 300);
        sessions.trackLogin(victim);
        jdbc.update("INSERT INTO oauth2_authorization VALUES ('victim')");
        jdbc.execute("ALTER TABLE oauth2_authorization RENAME TO unavailable");
        try {
            assertThatThrownBy(() -> sessions.forceLogout("victim")).isInstanceOf(ServiceException.class);
            assertThat(sessions.isBlacklisted("victim")).isTrue();
            assertThatThrownBy(() -> sessions.trackLogin(victim)).isInstanceOf(ServiceException.class);
            assertThat(redis.opsForZSet().score(PENDING, "victim")).isPositive();
            assertHealthy(sessions);
        } finally {
            jdbc.execute("ALTER TABLE unavailable RENAME TO oauth2_authorization");
        }
        var restarted = new OnlineUserAdapter(redis, JSON, jdbc);
        for (int i = 0; i < 2; i++) {
            // 第二次还原为 SQL 已提交、尚未 ACK 的任务。
            retry(restarted, redis, "victim");
            assertThat(jdbc.queryForObject("SELECT count(*) FROM oauth2_authorization WHERE eagle_access_jti='victim'",
                    Integer.class)).isZero();
            assertThat(redis.opsForZSet().score(PENDING, "victim")).isNull();
            assertThat(redis.opsForHash().hasKey("online:revoke:meta", "victim")).isFalse();
            assertThat(restarted.isBlacklisted("victim")).isTrue();
        }
        var tx = new TransactionTemplate(new DataSourceTransactionManager(
                java.util.Objects.requireNonNull(jdbc.getDataSource())));
        jdbc.update("INSERT INTO oauth2_authorization VALUES ('rollback')");
        sessions.trackLogin(info("rollback", 86, GROUP, 300));
        tx.executeWithoutResult(status -> {
            sessions.forceLogout("rollback");
            assertThat(redis.opsForZSet().score(PENDING, "rollback")).isPositive();
            status.setRollbackOnly();
        });
        assertThat(jdbc.queryForObject("SELECT count(*) FROM oauth2_authorization WHERE eagle_access_jti='rollback'",
                Integer.class)).isOne();
        retry(restarted, redis, "rollback");
        assertThat(restarted.isBlacklisted("rollback")).isTrue();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM oauth2_authorization WHERE eagle_access_jti='rollback'",
                Integer.class)).isZero();
        sessions.trackLogin(info("partial", 86, GROUP, 300));
        redis.opsForValue().set("token:blacklist:partial", "1", Duration.ofSeconds(300));
        assertHealthy(sessions);
        assertThat(redis.opsForZSet().score(PENDING, "partial")).isPositive();
        jdbc.execute("ALTER TABLE oauth2_authorization RENAME TO unavailable");
        try {
            for (int i = 0; i < 9; i++) {
                retry(restarted, redis, "partial");
            }
            assertThat(redis.opsForZSet().score(PENDING, "partial")).isNull();
            assertThat(redis.opsForSet().isMember("online:revoke:exhausted", "partial")).isTrue();
        } finally {
            jdbc.execute("ALTER TABLE unavailable RENAME TO oauth2_authorization");
        }
        sessions.forceLogout("partial");
        assertThat(redis.opsForSet().size("online:revoke:exhausted")).isZero();
        assertHealthy(sessions);
        sessions.forceLogout("other");
        sessions.forceLogout("survivor");
        System.out.println("U05 legacyMarker=1 jdbcInterrupted=1 ackInterrupted=1 rolledBack=1 retryLimit=8 manual=1 survivors=2");
    }

    private static void retry(OnlineUserAdapter sessions, StringRedisTemplate redis, String token) {
        redis.opsForZSet().add(PENDING, token, 0);
        sessions.retryRevocations();
    }

    private static void assertHealthy(OnlineUserAdapter sessions) {
        for (String tenant : new String[]{GROUP, null}) {
            assertThat(sessions.page(tenant, 0, 10).users()).extracting(OnlineUserInfo::tokenId)
                    .containsExactlyInAnyOrder("survivor", "other");
            assertThat(sessions.count(tenant)).isEqualTo(2);
            assertThat(sessions.findOnlineAccountIds(tenant, Set.of(84L, 85L, 86L))).containsOnly(84L, 85L);
        }
    }

    private static void rolling(OnlineUserAdapter sessions, StringRedisTemplate redis, JdbcTemplate jdbc,
                                GenericContainer<?> container) throws Exception {
        var sql = new AtomicInteger();
        var counted = new JdbcTemplate(java.util.Objects.requireNonNull(jdbc.getDataSource())) {
            @Override
            public int update(String statement, @Nullable Object @Nullable ... args) {
                sql.incrementAndGet();
                return super.update(statement, args);
            }
        };
        var worker = new OnlineUserAdapter(redis, JSON, counted);
        for (int i = 0; i < 128; i++) {
            redis.opsForSet().add("account:online:87", "old-expired-" + i);
        }
        sessions.trackLogin(info("rolling-active", 87, GROUP, 300));
        for (int round = 0; round < 4; round++) {
            String prefix = "rolling-" + round + "-";
            for (int n = 0; n < 128; n++) {
                sessions.trackLogin(info(prefix + n, 87, GROUP, 1));
            }
            await().atMost(Duration.ofSeconds(6)).until(() -> !redis.hasKey("online:users:" + prefix + 127));
            for (int n = 0; n < 2; n++) {
                assertThat(sessions.listJtisByAccount(87L)).containsExactly("rolling-active");
            }
            assertThat(redis.opsForZSet().size("online:deadline:u:87")).isOne();
            assertThat(redis.opsForSet().size("account:online:87")).isOne();
        }
        var start = SessionIndexProbe.stats(container);
        long begin = System.nanoTime();
        worker.listJtisByAccount(87L).forEach(worker::forceLogout);
        long ms = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - begin);
        long commands = SessionIndexProbe.stats(container)[0] - start[0];
        assertThat(sql.get()).isOne();
        assertThat(commands).isLessThan(100);
        assertThat(ms).isLessThan(5000);
        assertThat(sessions.isBlacklisted("rolling-active")).isTrue();
        assertThat(redis.opsForZSet().size("online:deadline:u:87")).isZero();
        assertThat(sessions.listJtisByAccount(87L)).isEmpty();
        System.out.printf("U07 expired=512 legacyStale=128 live=1 reverse=1 commands=%d sql=%d elapsedMs=%d%n",
                commands, sql.get(), ms);
    }

    private SessionMaintenanceProbe() {
    }
}
