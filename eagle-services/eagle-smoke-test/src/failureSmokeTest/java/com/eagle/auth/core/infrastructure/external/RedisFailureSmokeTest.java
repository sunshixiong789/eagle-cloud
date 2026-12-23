package com.eagle.auth.core.infrastructure.external;

import com.eagle.auth.core.infrastructure.adapter.OnlineUserAdapter;
import com.eagle.common.exception.DomainException;
import com.eagle.common.exception.ServiceException;
import com.eagle.idempotency.annotation.IdempotencyMode;
import com.eagle.idempotency.annotation.Idempotent;
import com.eagle.idempotency.aspect.IdempotencyAspect;
import com.eagle.idempotency.properties.IdempotencyProperties;
import com.eagle.redis.lock.RedisDistributedLock;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;
import org.redisson.spring.data.connection.RedissonConnectionFactory;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import org.springframework.context.support.StaticApplicationContext;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

/** 独占 Redis，所有故障只作用于本次创建的临时容器。 */
class RedisFailureSmokeTest {

    @Test
    @DisplayName("Redis 拒写、超时和重启期间会话、短信、业务键及互斥均不能假成功")
    void shouldProtectCriticalStateWhenRedisFails() throws Exception {
        try (var redis = new GenericContainer<>("redis:8.6.1-alpine").withExposedPorts(6379)
                .withCommand("redis-server", "--appendonly", "yes", "--appendfsync", "always");
             var db = new PostgreSQLContainer("postgres:16-alpine");
             var context = new StaticApplicationContext()) {
            redis.start();
            db.start();
            var jdbc = new JdbcTemplate(new DriverManagerDataSource(db.getJdbcUrl(), db.getUsername(), db.getPassword()));
            jdbc.execute("CREATE TABLE oauth2_authorization(eagle_access_jti text)");
            jdbc.update("INSERT INTO oauth2_authorization VALUES ('session')");
            var writes = new AtomicInteger();
            var locks = new AtomicInteger();
            var docker = redis.getDockerClient();
            RedissonClient client = connect(redis);
            try {
                var template = template(client);
                var sms = new RedisSmsCodeStore(template);
                var sessions = new OnlineUserAdapter(template, JsonMapper.builder().build(), jdbc);
                var lock = new RedisDistributedLock(client);
                var service = business(client, context, writes);
                SessionMaintenanceProbe.verify(sessions, template, jdbc, redis);
                SessionIndexProbe.verify(sessions, template, redis);
                ResultReplayProbe.beforeRestart(client, context, jdbc);
                limit(redis, "1");
                try {
                    assertThatThrownBy(() -> sms.reserve("test", "sample", "attempt")).isInstanceOf(ServiceException.class);
                    assertThatThrownBy(() -> sessions.forceLogout("session")).isInstanceOf(ServiceException.class);
                    assertThatThrownBy(() -> service.apply("once")).isInstanceOf(RuntimeException.class);
                    assertThatThrownBy(() -> lock.tryLock("mutex", 0, 2, locks::incrementAndGet))
                            .isInstanceOf(RuntimeException.class);
                    assertThat(writes.get() + locks.get()).isZero();
                    assertThat(jdbc.queryForObject("SELECT count(*) FROM oauth2_authorization", Long.class)).isOne();
                } finally {
                    limit(redis, "0");
                }
                assertThat(sms.reserve("test", "sample", "attempt")).isTrue();
                assertThat(sms.consume("test", "sample")).isTrue();
                assertThat(sms.consume("test", "sample")).isFalse();
                // 连续 5 次输错验证码后自动作废，第 6 次即便传正确验证码也必须拒绝。
                assertThat(sms.reserve("cap", "right", "attempt")).isTrue();
                for (int i = 0; i < 5; i++) {
                    assertThat(sms.consume("cap", "wrong")).isFalse();
                }
                assertThat(sms.consume("cap", "right")).isFalse();
                sessions.forceLogout("session");
                assertThat(jdbc.queryForObject("SELECT count(*) FROM oauth2_authorization", Long.class)).isZero();
                assertThat(sessions.isBlacklisted("session")).isTrue();
                service.apply("once");
                assertThat(lock.tryLock("mutex", 0, 2, locks::incrementAndGet)).isOne();

                docker.pauseContainerCmd(redis.getContainerId()).exec();
                try {
                    assertThatThrownBy(() -> sessions.count("small")).isInstanceOf(ServiceException.class);
                    assertThatThrownBy(() -> sessions.page("small", 0, 10)).isInstanceOf(ServiceException.class);
                    assertThatThrownBy(() -> sessions.isBlacklisted("session")).isInstanceOf(ServiceException.class);
                    assertThatThrownBy(() -> sms.consume("test", "sample")).isInstanceOf(ServiceException.class);
                    assertThatThrownBy(() -> service.apply("timeout")).isInstanceOf(RuntimeException.class);
                    assertThatThrownBy(() -> lock.tryLock("timeout", 0, 2, locks::incrementAndGet))
                            .isInstanceOf(RuntimeException.class);
                    assertThat(writes.get()).isOne();
                    assertThat(locks.get()).isOne();
                } finally {
                    docker.unpauseContainerCmd(redis.getContainerId()).exec();
                }
            } finally {
                client.shutdown();
            }
            docker.restartContainerCmd(redis.getContainerId()).exec();
            // Docker 重启会重新分配宿主端口，按重启后的映射创建全新客户端。
            await().atMost(Duration.ofSeconds(25)).until(() ->
                    "PONG".equals(redis.execInContainer("redis-cli", "PING").getStdout().trim()));
            var recovered = connect(redis);
            try {
                var template = template(recovered);
                var sessions = new OnlineUserAdapter(template, JsonMapper.builder().build(), jdbc);
                var sms = new RedisSmsCodeStore(template);
                var service = business(recovered, context, writes);
                var lock = new RedisDistributedLock(recovered);
                await().atMost(Duration.ofSeconds(25)).ignoreExceptions().until(() -> sessions.isBlacklisted("session"));
                ResultReplayProbe.afterRestart(recovered, context, jdbc);
                assertThat(sessions.count("small")).isEqualTo(2);
                assertThat(sessions.page("small", 0, 1).users()).hasSize(1);
                assertThat(sms.consume("test", "sample")).isFalse();
                assertThat(sms.reserve("recovered", "new", "retry")).isTrue();
                assertThat(sms.consume("recovered", "new")).isTrue();
                assertThat(sms.consume("recovered", "new")).isFalse();
                sessions.forceLogout("session");
                assertThat(sessions.isBlacklisted("session")).isTrue();
                assertThatThrownBy(() -> service.apply("once")).isInstanceOf(DomainException.class);
                assertThat(writes.get()).isOne();
                assertThat(lock.tryLock("mutex", 0, 2, locks::incrementAndGet)).isEqualTo(2);
                System.out.printf("EAGLE_PROBE %s %s%n", System.getenv("EAGLE_CANDIDATE_SHA"),
                        System.getenv("EAGLE_CANDIDATE_RUN"));
            } finally {
                recovered.shutdown();
            }
        }
    }

    private static RedissonClient connect(GenericContainer<?> redis) {
        var ports = redis.getDockerClient().inspectContainerCmd(redis.getContainerId()).exec()
                .getNetworkSettings().getPorts().getBindings();
        var bindings = ports.get(com.github.dockerjava.api.model.ExposedPort.tcp(6379));
        var binding = java.util.Objects.requireNonNull(bindings)[0];
        Config config = new Config();
        config.useSingleServer().setAddress("redis://" + redis.getHost() + ":" + binding.getHostPortSpec())
                .setTimeout(700).setRetryAttempts(0).setConnectionMinimumIdleSize(1);
        return Redisson.create(config);
    }

    private static StringRedisTemplate template(RedissonClient client) throws Exception {
        var factory = new RedissonConnectionFactory(client);
        factory.afterPropertiesSet();
        return new StringRedisTemplate(factory);
    }

    private static BusinessWrite business(RedissonClient client, StaticApplicationContext context, AtomicInteger writes) {
        var proxy = new AspectJProxyFactory(new BusinessWrite(writes));
        proxy.addAspect(new IdempotencyAspect(client, new IdempotencyProperties(), header -> "",
                JsonMapper.builder().build(), context));
        return proxy.getProxy();
    }

    private static void limit(GenericContainer<?> redis, String value) throws Exception {
        var result = redis.execInContainer("redis-cli", "CONFIG", "SET", "maxmemory", value);
        assertThat(result.getStdout().trim()).isEqualTo("OK");
    }

    static class BusinessWrite {
        private final AtomicInteger calls;

        BusinessWrite(AtomicInteger calls) {
            this.calls = calls;
        }

        @Idempotent(mode = IdempotencyMode.BUSINESS_KEY, key = "#p0")
        public void apply(String key) {
            calls.incrementAndGet();
        }
    }
}
