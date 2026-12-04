package com.eagle.outbox;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.namastack.outbox.Outbox;
import io.namastack.outbox.annotation.OutboxHandler;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.mysql.MySQLContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.awaitility.Awaitility.await;

class OutboxDatabaseSmokeTest {

    @Test
    void verifiesOutboxOnPostgreSql16() throws IOException {
        try (var database = new PostgreSQLContainer("postgres:16-alpine")) {
            database.start();
            verifyDatabase(database.getJdbcUrl(), database.getUsername(), database.getPassword(),
                    "classpath:db/outbox/postgresql");
        }
    }

    @Test
    void verifiesOutboxOnMySql84() throws IOException {
        try (var database = new MySQLContainer("mysql:8.4")
                .withUrlParam("connectionTimeZone", "UTC")
                .withUrlParam("forceConnectionTimeZoneToSession", "true")) {
            database.start();
            verifyDatabase(database.getJdbcUrl(), database.getUsername(), database.getPassword(),
                    "classpath:db/outbox/mysql");
        }
    }

    private static void verifyDatabase(String url, String username, String password, String migrations)
            throws IOException {
        var flyway = Flyway.configure().dataSource(url, username, password).locations(migrations).load();
        assertThat(flyway.migrate().migrationsExecuted).isEqualTo(1);
        flyway.validate();

        try (var application = new SpringApplicationBuilder(TestApp.class).web(WebApplicationType.NONE)
                .properties(Map.of(
                        "spring.datasource.url", url,
                        "spring.datasource.username", username,
                        "spring.datasource.password", password,
                        "spring.flyway.enabled", "false",
                        "namastack.outbox.polling.fixed.interval", "100ms",
                        "namastack.outbox.retry.policy", "fixed",
                        "namastack.outbox.retry.fixed.delay", "100ms",
                        "eagle.outbox.retention.batch-size", "1"))
                .run()) {
            var jdbc = application.getBean(JdbcClient.class);
            var transactionManager = application.getBean(PlatformTransactionManager.class);
            var transaction = new TransactionTemplate(transactionManager);
            var outbox = application.getBean(Outbox.class);
            var maintenance = application.getBean(OutboxMaintenance.class);
            var handler = application.getBean(TestHandler.class);
            jdbc.sql("CREATE TABLE smoke_business (id INT PRIMARY KEY)").update();

            transaction.executeWithoutResult(status -> {
                jdbc.sql("INSERT INTO smoke_business (id) VALUES (1)").update();
                outbox.schedule(new TestEvent("rollback"), "rollback");
                assertThat(statusOf(jdbc, "rollback")).isEqualTo("NEW");
                status.setRollbackOnly();
            });
            assertThat(jdbc.sql("SELECT COUNT(*) FROM smoke_business").query(Long.class).single()).isZero();
            assertThat(jdbc.sql("SELECT COUNT(*) FROM outbox_record WHERE record_key = 'rollback'")
                    .query(Long.class).single()).isZero();

            transaction.executeWithoutResult(status -> outbox.schedule(new TestEvent("retry"), "retry"));
            await().atMost(Duration.ofSeconds(20))
                    .untilAsserted(() -> assertThat(statusOf(jdbc, "retry")).isEqualTo("COMPLETED"));
            assertThat(handler.attempts.get()).isEqualTo(2);

            verifyMaintenance(jdbc, transaction, maintenance);
            verifyManualRetry(jdbc, transaction);
        }
    }

    private static void verifyMaintenance(JdbcClient jdbc, TransactionTemplate transaction,
                                          OutboxMaintenance maintenance) {
        var meters = new SimpleMeterRegistry();
        try {
            maintenance.bindTo(meters);
            var oldest = meters.get("eagle.outbox.oldest.pending").gauge();
            assertThat(oldest.value()).isZero();

            Instant now = Instant.now();
            insertFixture(jdbc, "oldest", "COMPLETED", now.minus(Duration.ofDays(10)), now);
            insertFixture(jdbc, "eligible", "COMPLETED", now.minus(Duration.ofDays(9)), now);
            insertFixture(jdbc, "recent", "COMPLETED", now.minus(Duration.ofDays(6)), now);
            insertFixture(jdbc, "failed", "FAILED", now.minus(Duration.ofDays(10)), now);
            insertFixture(jdbc, "pending", "NEW", now.minusSeconds(420), now.plusSeconds(120));
            assertThat(oldest.value()).isCloseTo(420, within(10.0));

            transaction.executeWithoutResult(status -> {
                assertThat(jdbc.sql("SELECT id FROM outbox_record WHERE id = 'oldest' FOR UPDATE")
                        .query(String.class).single()).isEqualTo("oldest");
                var otherInstance = CompletableFuture.runAsync(maintenance::purgeCompleted);
                await().atMost(Duration.ofSeconds(10)).until(otherInstance::isDone);
                otherInstance.join();
                assertThat(statusOf(jdbc, "oldest")).isEqualTo("COMPLETED");
            });
            assertThat(jdbc.sql("SELECT id FROM outbox_record ORDER BY id").query(String.class).list())
                    .doesNotContain("eligible");
            maintenance.purgeCompleted();
            assertThat(jdbc.sql("SELECT id FROM outbox_record ORDER BY id").query(String.class).list())
                    .contains("failed", "pending", "recent").doesNotContain("oldest");
        } finally {
            meters.close();
        }
    }

    private static void verifyManualRetry(JdbcClient jdbc, TransactionTemplate transaction) throws IOException {
        String retry = new ClassPathResource("db/outbox/operations/retry_failed.sql")
                .getContentAsString(StandardCharsets.UTF_8);
        transaction.executeWithoutResult(status -> {
            assertThat(jdbc.sql(retry).param("recent").update()).isZero();
            assertThat(jdbc.sql(retry).param("failed").update()).isEqualTo(1);
            assertThat(jdbc.sql("SELECT status FROM outbox_record WHERE id = 'failed' AND record_key = 'failed'"
                    + " AND payload = '{\"value\":\"fixture\"}' AND failure_count = 0")
                    .query(String.class).single()).isEqualTo("NEW");
            assertThat(jdbc.sql(retry).param("failed").update()).isZero();
        });
        await().atMost(Duration.ofSeconds(20))
                .untilAsserted(() -> assertThat(statusOf(jdbc, "failed")).isEqualTo("COMPLETED"));
    }

    private static void insertFixture(JdbcClient jdbc, String id, String status, Instant createdAt, Instant retryAt) {
        jdbc.sql("""
                INSERT INTO outbox_record (id, status, record_key, record_type, payload, created_at, completed_at,
                    next_retry_at, failure_count, partition_no, handler_id)
                VALUES (?, ?, ?, ?, '{"value":"fixture"}', ?, ?, ?, ?, 0, 'smoke')
                """).param(id).param(status).param(id).param(TestEvent.class.getName())
                .param(Timestamp.from(createdAt))
                .param(6, "COMPLETED".equals(status) ? Timestamp.from(createdAt) : null, Types.TIMESTAMP)
                .param(Timestamp.from(retryAt)).param("FAILED".equals(status) ? 8 : 0)
                .update();
    }

    private static String statusOf(JdbcClient jdbc, String key) {
        return jdbc.sql("SELECT status FROM outbox_record WHERE record_key = ?")
                .param(key).query(String.class).single();
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    static class TestApp {

        @Bean
        TestHandler testHandler() {
            return new TestHandler();
        }
    }

    public record TestEvent(String value) {
    }

    public static class TestHandler {

        private final AtomicInteger attempts = new AtomicInteger();

        @OutboxHandler(id = "smoke")
        public void handle(TestEvent event) {
            if (attempts.incrementAndGet() == 1) {
                throw new IllegalStateException("first delivery should fail");
            }
        }
    }
}
