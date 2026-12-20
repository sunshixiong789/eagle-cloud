package com.eagle.smoke;

import com.eagle.common.http.HttpClientProperties;
import com.eagle.http.client.error.EagleResponseErrorHandler;
import com.eagle.http.client.support.EagleRestClientCustomizer;
import com.eagle.resilience.config.EagleResilienceAutoConfiguration;
import com.eagle.resilience.properties.ResilienceProperties;
import com.sun.net.httpserver.HttpServer;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DependencyBudgetSmokeTest {

    @Test
    @DisplayName("RestClient 慢写超时只发一次，依赖恢复后可重新提交")
    void shouldLimitWritesWhenRemoteIsSlow() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var count = new AtomicInteger();
        var reads = new AtomicInteger();
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            server.setExecutor(pool);
            server.createContext("/", exchange -> {
                try (exchange) {
                    boolean slow = "GET".equals(exchange.getRequestMethod())
                            ? reads.incrementAndGet() <= 3 : count.incrementAndGet() == 1;
                    if (slow) {
                        try {
                            Thread.sleep(3500);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            return;
                        }
                    }
                    exchange.sendResponseHeaders(204, -1);
                }
            });
            server.start();
            try {
                var props = new HttpClientProperties();
                props.setConnectTimeout(Duration.ofMillis(500));
                props.setReadTimeout(Duration.ofMillis(800));
                var builder = RestClient.builder().baseUrl("http://127.0.0.1:" + server.getAddress().getPort());
                new EagleRestClientCustomizer(props, List.of(), new EagleResponseErrorHandler(
                        JsonMapper.builder().build())).customize(builder);
                var client = builder.build();
                long start = System.nanoTime();
                assertThatThrownBy(() -> client.post().uri("/").retrieve().toBodilessEntity())
                        .isInstanceOf(ResourceAccessException.class);
                long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
                assertThat(elapsed).isLessThan(3000);
                assertThat(count.get()).isOne();
                assertThat(client.post().uri("/").retrieve().toBodilessEntity().getStatusCode().value()).isEqualTo(204);
                assertThat(count.get()).isEqualTo(2);
                System.out.printf("P1_EVIDENCE rest method=POST attempts=1 elapsedMs=%d recovered=204%n", elapsed);
                var retry = new EagleResilienceAutoConfiguration().retryRegistry(new ResilienceProperties())
                        .retry("eagle-default");
                long readStart = System.nanoTime();
                assertThatThrownBy(() -> retry.executeSupplier(() -> client.get().uri("/").retrieve().toBodilessEntity()))
                        .isInstanceOf(ResourceAccessException.class);
                long readElapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - readStart);
                assertThat(reads.get()).isEqualTo(3);
                assertThat(readElapsed).isBetween(3500L, 5500L);
                assertThat(retry.executeSupplier(() -> client.get().uri("/").retrieve().toBodilessEntity())
                        .getStatusCode().value()).isEqualTo(204);
                assertThat(reads.get()).isEqualTo(4);
                System.out.printf("P1_EVIDENCE rest method=GET attempts=3 elapsedMs=%d recovered=204%n", readElapsed);
                marker();
            } finally {
                server.stop(0);
            }
        }
    }

    @Test
    @DisplayName("外层并发从一个增至十个时每对嵌套事务占用两个连接，内层提交与外层回滚相互独立")
    void shouldIsolateCommitsWhenNestedTransactionsFillPool() throws Exception {
        try (var db = new PostgreSQLContainer("postgres:16-alpine");
             var source = new HikariDataSource();
             var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            db.start();
            source.setJdbcUrl(db.getJdbcUrl());
            source.setUsername(db.getUsername());
            source.setPassword(db.getPassword());
            source.setMaximumPoolSize(20);
            source.setConnectionTimeout(5000);
            var jdbc = new JdbcTemplate(source);
            jdbc.execute("create table nested_probe (id integer primary key)");
            var manager = new DataSourceTransactionManager(source);
            var outer = new TransactionTemplate(manager);
            var inner = new TransactionTemplate(manager);
            inner.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            for (int concurrency : List.of(1, 4, 8, 10)) {
                jdbc.execute("truncate nested_probe");
                verifyNested(source, jdbc, workers, outer, inner, concurrency);
            }
            System.out.println("P1_EVIDENCE nested outer=8 inner=8 active=16 max=20 waiting=0 committed=8 rolledBack=8");
            marker();
        }
    }

    private static void verifyNested(HikariDataSource source, JdbcTemplate jdbc, ExecutorService workers,
                                     TransactionTemplate outer, TransactionTemplate inner, int concurrency) throws Exception {
        long start = System.nanoTime();
        var acquired = new CountDownLatch(concurrency);
        var release = new CountDownLatch(1);
        var jobs = new ArrayList<Future<?>>();
        for (int i = 1; i <= concurrency; i++) {
            int id = i;
            jobs.add(workers.submit(() -> outer.executeWithoutResult(tx -> {
                jdbc.update("insert into nested_probe values (?)", -id);
                inner.executeWithoutResult(child -> {
                    jdbc.update("insert into nested_probe values (?)", id);
                    acquired.countDown();
                    try {
                        assertThat(release.await(15, TimeUnit.SECONDS)).isTrue();
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException(ex);
                    }
                });
                tx.setRollbackOnly();
            })));
        }
        try {
            assertThat(acquired.await(12, TimeUnit.SECONDS)).isTrue();
            var pool = source.getHikariPoolMXBean();
            assertThat(pool.getActiveConnections()).isEqualTo(2 * concurrency);
            assertThat(pool.getThreadsAwaitingConnection()).isZero();
            System.out.printf("CAP TX outer=%d active=%d waiting=%d acquireMs=%d%n", concurrency,
                    pool.getActiveConnections(), pool.getThreadsAwaitingConnection(),
                    TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
        } finally {
            release.countDown();
        }
        for (var job : jobs) {
            job.get(10, TimeUnit.SECONDS);
        }
        assertThat(jdbc.queryForList("select id from nested_probe order by id", Integer.class))
                .containsExactlyElementsOf(java.util.stream.IntStream.rangeClosed(1, concurrency).boxed().toList());
        System.out.printf("CAP TX_DONE committed=%d rolledBack=%d elapsedMs=%d%n", concurrency, concurrency,
                TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start));
    }

    private static void marker() {
        System.out.printf("EAGLE_PROBE %s %s%n", System.getenv("EAGLE_CANDIDATE_SHA"),
                System.getenv("EAGLE_CANDIDATE_RUN"));
    }
}
