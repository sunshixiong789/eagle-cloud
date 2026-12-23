package com.eagle.auth.core.infrastructure.external;

import com.eagle.common.exception.ConflictException;
import com.eagle.idempotency.annotation.IdempotencyMode;
import com.eagle.idempotency.annotation.Idempotent;
import com.eagle.idempotency.aspect.IdempotencyAspect;
import com.eagle.idempotency.properties.IdempotencyProperties;
import com.eagle.idempotency.support.IdempotencyTokenResolver;
import org.redisson.api.RedissonClient;
import org.springframework.aop.aspectj.annotation.AspectJProxyFactory;
import org.springframework.context.support.StaticApplicationContext;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

final class ResultReplayProbe {
    private static final AtomicInteger CALLS = new AtomicInteger();
    private static final AtomicInteger ENTITY_CALLS = new AtomicInteger();

    static void beforeRestart(RedissonClient redis, StaticApplicationContext context, JdbcTemplate db) throws Exception {
        db.execute("create table receipts (request_key text primary key, payload text not null)");
        var start = new CountDownLatch(1);
        var finish = new CountDownLatch(1);
        var writer = proxy(redis, context, db, start, finish);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var result = pool.submit(() -> writer.submit("alpha"));
            try {
                assertThat(start.await(8, TimeUnit.SECONDS)).isTrue();
                // 处理中占位应绑定较短的 processingLeaseSeconds（15s），而不是 resultCacheSeconds（3600s）。
                long pendingTtl = singleKeyTtl(redis, "probe:result-v2:*");
                assertThat(pendingTtl).isGreaterThan(0L).isLessThanOrEqualTo(15_000L);
                assertThatThrownBy(() -> writer.submit("alpha")).isInstanceOf(ConflictException.class);
            } finally {
                finish.countDown();
            }
            assertThat(result.get()).isEqualTo("alpha");
            long doneTtl = singleKeyTtl(redis, "probe:result-v2:*");
            assertThat(doneTtl).isGreaterThan(3_500_000L);
            assertThatThrownBy(() -> writer.submit("beta")).isInstanceOf(ConflictException.class);
        }
        var entityTags = new LinkedHashSet<>(List.of("b", "a"));
        var entityMap = new LinkedHashMap<String, Integer>();
        entityMap.put("z", 1);
        entityMap.put("a", 2);
        var created = writer.submitEntity(entityTags, entityMap);
        assertThat(created.getStatusCode().value()).isEqualTo(201);
        assertThat(created.getHeaders().getFirst("X-Receipt")).isEqualTo("ok");
        assertThat(created.getBody()).isEqualTo("entity-ok");
    }

    static void afterRestart(RedissonClient redis, StaticApplicationContext context, JdbcTemplate db) throws Exception {
        var writer = proxy(redis, context, db, new CountDownLatch(0), new CountDownLatch(0));
        assertThat(writer.submit("alpha")).isEqualTo("alpha");
        assertThat(CALLS.get()).isOne();
        var reorderedTags = new LinkedHashSet<>(List.of("a", "b"));
        var reorderedMap = new LinkedHashMap<String, Integer>();
        reorderedMap.put("a", 2);
        reorderedMap.put("z", 1);
        var replayed = writer.submitEntity(reorderedTags, reorderedMap);
        assertThat(replayed.getStatusCode().value()).isEqualTo(201);
        assertThat(replayed.getHeaders().getFirst("X-Receipt")).isEqualTo("ok");
        assertThat(replayed.getBody()).isEqualTo("entity-ok");
        assertThat(ENTITY_CALLS.get()).isOne();
        // 丢失结果缓存后，由业务唯一键兜底，不能重复产生持久副作用。
        redis.getKeys().deleteByPattern("probe:result-v2:*");
        assertThat(writer.submit("alpha")).isEqualTo("alpha");
        assertThat(CALLS.get()).isEqualTo(2);
        assertThat(db.queryForObject("select count(*) from receipts", Integer.class)).isOne();
        System.out.println("T15 concurrentConflicts=1 mismatch=1 restartReplay=1 afterCacheLossRows=1 entityReplay=1");
    }

    private static long singleKeyTtl(RedissonClient redis, String pattern) {
        String key = redis.getKeys().getKeysStreamByPattern(pattern).findFirst().orElseThrow();
        return redis.getBucket(key).remainTimeToLive();
    }

    private static Writer proxy(RedissonClient redis, StaticApplicationContext context, JdbcTemplate db,
                                CountDownLatch started, CountDownLatch finish) {
        var proxy = new AspectJProxyFactory(new Writer(db, started, finish));
        var properties = new IdempotencyProperties();
        properties.setKeyPrefix("probe:");
        properties.setProcessingLeaseSeconds(15);
        properties.setResultCacheSeconds(3600);
        proxy.addAspect(new IdempotencyAspect(redis, properties, new IdempotencyTokenResolver() {
            public String resolveSubject() { return "caller"; }
            public String resolveToken(String header) { return "receipt"; }
        }, JsonMapper.builder().build(), context));
        return proxy.getProxy();
    }

    static class Writer {
        private final JdbcTemplate db;
        private final CountDownLatch started;
        private final CountDownLatch finish;

        Writer(JdbcTemplate db, CountDownLatch started, CountDownLatch finish) {
            this.db = db;
            this.started = started;
            this.finish = finish;
        }

        @Idempotent(mode = IdempotencyMode.RESULT_CACHE)
        public String submit(String payload) throws Exception {
            CALLS.incrementAndGet();
            db.update("insert into receipts values ('caller:receipt',?) on conflict do nothing", payload);
            started.countDown();
            assertThat(finish.await(10, TimeUnit.SECONDS)).isTrue();
            var original = db.queryForObject("select payload from receipts where request_key='caller:receipt'", String.class);
            if (!payload.equals(original)) {
                throw new IllegalStateException("请求内容冲突");
            }
            return java.util.Objects.requireNonNull(original);
        }

        @Idempotent(mode = IdempotencyMode.RESULT_CACHE)
        public ResponseEntity<String> submitEntity(Set<String> tags, Map<String, Integer> counts) {
            ENTITY_CALLS.incrementAndGet();
            return ResponseEntity.status(201).header("X-Receipt", "ok").body("entity-ok");
        }
    }
}
