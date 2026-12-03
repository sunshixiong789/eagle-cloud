package com.eagle.outbox;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.support.TransactionOperations;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

class OutboxMaintenance implements MeterBinder {

    private final JdbcClient jdbc;
    private final TransactionOperations transaction;
    private final String claimSql;
    private final String purgeSql;
    private final String oldestSql;
    private final OutboxRetentionProperties retention;
    private final Clock clock;

    OutboxMaintenance(JdbcClient jdbc, TransactionOperations transaction, String recordTable,
                      OutboxRetentionProperties retention, Clock clock) {
        this.jdbc = jdbc;
        this.transaction = transaction;
        this.retention = retention;
        this.clock = clock;
        this.claimSql = """
                SELECT id FROM %s WHERE status = 'COMPLETED' AND completed_at < :cutoff
                ORDER BY completed_at, id LIMIT :batch FOR UPDATE SKIP LOCKED
                """.formatted(recordTable);
        this.purgeSql = """
                DELETE FROM %s WHERE id IN (:ids) AND status = 'COMPLETED'
                """.formatted(recordTable);
        this.oldestSql = """
                SELECT min(created_at) FROM %s WHERE status = 'NEW'
                """.formatted(recordTable);
    }

    @Scheduled(fixedDelayString = "${eagle.outbox.retention.interval:PT1M}",
            initialDelayString = "${eagle.outbox.retention.interval:PT1M}")
    void purgeCompleted() {
        var cutoff = Timestamp.from(clock.instant().minus(retention.completedAge()));
        // 锁和删除共用事务，其他实例可同时跳过这批记录。
        transaction.executeWithoutResult(status -> {
            var ids = jdbc.sql(claimSql).param("cutoff", cutoff).param("batch", retention.batchSize())
                    .query(String.class).list();
            if (!ids.isEmpty()) {
                jdbc.sql(purgeSql).param("ids", ids).update();
            }
        });
    }

    @Override
    public void bindTo(MeterRegistry registry) {
        Gauge.builder("eagle.outbox.oldest.pending", this, OutboxMaintenance::oldestPendingSeconds)
                .baseUnit("seconds")
                .description("Age of the oldest outstanding Outbox record")
                .register(registry);
    }

    private double oldestPendingSeconds() {
        return jdbc.sql(oldestSql).query(Timestamp.class).optional()
                .map(Timestamp::toInstant).map(this::ageInSeconds).orElse(0.0);
    }

    private double ageInSeconds(Instant createdAt) {
        return Math.max(0.0, Duration.between(createdAt, clock.instant()).toMillis() / 1000.0);
    }
}
