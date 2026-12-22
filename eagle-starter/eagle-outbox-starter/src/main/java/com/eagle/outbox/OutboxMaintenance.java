package com.eagle.outbox;

import io.micrometer.core.instrument.FunctionCounter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.config.IntervalTask;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;
import org.springframework.transaction.support.TransactionOperations;

import javax.sql.DataSource;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Outbox 维护组件：按保留期分批清理已完成记录，并暴露最老待投递记录延迟及清理计数指标。
 */
@Slf4j
public class OutboxMaintenance implements MeterBinder, SchedulingConfigurer {

    static final int MAX_BATCHES_PER_RUN = 100;

    private final JdbcClient jdbc;
    private final TransactionOperations transaction;
    private final String recordTable;
    private final String claimSql;
    private final String purgeSql;
    private final String oldestSql;
    private final OutboxRetentionProperties retention;
    private final Clock clock;
    private final AtomicLong lastSuccess = new AtomicLong();
    private final AtomicLong sampleFailures = new AtomicLong();
    private final AtomicLong purgedCount = new AtomicLong();

    OutboxMaintenance(JdbcClient jdbc, TransactionOperations transaction, String recordTable,
                      OutboxRetentionProperties retention, Clock clock) {
        this(jdbc, transaction, recordTable, retention, clock, Dialect.LIMIT_SKIP_LOCKED);
    }

    OutboxMaintenance(JdbcClient jdbc, TransactionOperations transaction, String recordTable,
                      OutboxRetentionProperties retention, Clock clock, Dialect dialect) {
        this.jdbc = jdbc;
        this.transaction = transaction;
        this.recordTable = recordTable;
        this.retention = retention;
        this.clock = clock;
        this.claimSql = dialect.claimSql(recordTable);
        this.purgeSql = """
                DELETE FROM %s WHERE id IN (:ids) AND status = 'COMPLETED'
                """.formatted(recordTable);
        this.oldestSql = """
                SELECT min(created_at) FROM %s WHERE status = 'NEW'
                """.formatted(recordTable);
    }

    @Override
    public void configureTasks(ScheduledTaskRegistrar taskRegistrar) {
        if (retention.mode() == OutboxRetentionProperties.Mode.MANAGED) {
            return;
        }
        Duration interval = retention.interval();
        taskRegistrar.addFixedDelayTask(new IntervalTask(this::purgeCompleted, interval, interval));
    }

    /**
     * 清理超过保留期的已完成记录。每批使用独立短事务认领并删除，连续排空积压直至不足一整批或达到单轮上限。
     */
    public void purgeCompleted() {
        if (retention.mode() == OutboxRetentionProperties.Mode.MANAGED) {
            return;
        }
        var cutoff = Timestamp.from(clock.instant().minus(retention.completedAge()));
        int batchSize = retention.batchSize();
        int totalPurged = 0;

        try {
            for (int batch = 0; batch < MAX_BATCHES_PER_RUN; batch++) {
                // 锁和删除共用短事务，避免长事务持锁，其他实例可同时跳过正在处理的记录。
                Integer deletedCount = transaction.execute(status -> {
                    var ids = jdbc.sql(claimSql)
                            .param("cutoff", cutoff)
                            .param("batch", batchSize)
                            .query(String.class)
                            .list();
                    if (ids.isEmpty()) {
                        return 0;
                    }
                    return jdbc.sql(purgeSql).param("ids", ids).update();
                });
                int deleted = deletedCount != null ? deletedCount : 0;
                totalPurged += deleted;
                if (deleted < batchSize) {
                    break;
                }
            }
        } catch (DataAccessException ex) {
            log.warn("Outbox completed record purge failed for table {}", recordTable, ex);
        } finally {
            if (totalPurged > 0) {
                purgedCount.addAndGet(totalPurged);
                log.debug("Purged {} completed outbox records from table {}", totalPurged, recordTable);
            }
        }
    }

    @Override
    public void bindTo(MeterRegistry registry) {
        Gauge.builder("eagle.outbox.oldest.pending", this, OutboxMaintenance::oldestPendingSeconds)
                .baseUnit("seconds")
                .description("Age of the oldest outstanding Outbox record")
                .register(registry);
        Gauge.builder("eagle.outbox.last.success", lastSuccess, AtomicLong::doubleValue)
                .baseUnit("seconds").description("Unix timestamp of last successful backlog sample")
                .register(registry);
        FunctionCounter.builder("eagle.outbox.sample.failures", sampleFailures, AtomicLong::doubleValue)
                .description("Number of failed backlog queries").register(registry);
        FunctionCounter.builder("eagle.outbox.retention.purged", purgedCount, value -> (double) value.get())
                .baseUnit("records")
                .description("Total number of completed Outbox records purged by retention")
                .register(registry);
    }

    private double oldestPendingSeconds() {
        try {
            double age = jdbc.sql(oldestSql).query(Timestamp.class).optional()
                    .map(Timestamp::toInstant).map(this::ageInSeconds).orElse(0.0);
            lastSuccess.set(clock.instant().getEpochSecond());
            return age;
        } catch (DataAccessException ex) {
            sampleFailures.incrementAndGet();
            log.warn("Failed to query oldest pending outbox record from table {}", recordTable, ex);
            return Double.NaN;
        }
    }

    private double ageInSeconds(Instant createdAt) {
        return Math.max(0.0, Duration.between(createdAt, clock.instant()).toMillis() / 1000.0);
    }

    static Dialect detectDialect(@Nullable DataSource dataSource) {
        if (dataSource == null) {
            return Dialect.LIMIT_SKIP_LOCKED;
        }
        try (var connection = dataSource.getConnection()) {
            return Dialect.fromDatabaseProductName(connection.getMetaData().getDatabaseProductName());
        } catch (SQLException ex) {
            log.warn("Failed to detect database dialect for outbox maintenance, falling back to LIMIT_SKIP_LOCKED", ex);
            return Dialect.LIMIT_SKIP_LOCKED;
        }
    }

    enum Dialect {
        LIMIT_SKIP_LOCKED,
        LIMIT_FOR_UPDATE,
        ORACLE_FETCH_SKIP_LOCKED,
        SQL_SERVER_TOP_READPAST;

        static Dialect fromDatabaseProductName(@Nullable String databaseProductName) {
            if (databaseProductName == null) {
                return LIMIT_SKIP_LOCKED;
            }
            return switch (databaseProductName.toLowerCase(Locale.ROOT)) {
                case "h2" -> LIMIT_FOR_UPDATE;
                case "oracle" -> ORACLE_FETCH_SKIP_LOCKED;
                case "microsoft sql server" -> SQL_SERVER_TOP_READPAST;
                default -> LIMIT_SKIP_LOCKED;
            };
        }

        String claimSql(String recordTable) {
            return switch (this) {
                case LIMIT_SKIP_LOCKED -> """
                        SELECT id FROM %s WHERE status = 'COMPLETED' AND completed_at < :cutoff
                        ORDER BY completed_at, id LIMIT :batch FOR UPDATE SKIP LOCKED
                        """.formatted(recordTable);
                case LIMIT_FOR_UPDATE -> """
                        SELECT id FROM %s WHERE status = 'COMPLETED' AND completed_at < :cutoff
                        ORDER BY completed_at, id LIMIT :batch FOR UPDATE
                        """.formatted(recordTable);
                case ORACLE_FETCH_SKIP_LOCKED -> """
                        SELECT id FROM %s WHERE status = 'COMPLETED' AND completed_at < :cutoff
                        ORDER BY completed_at, id FETCH FIRST :batch ROWS ONLY FOR UPDATE SKIP LOCKED
                        """.formatted(recordTable);
                case SQL_SERVER_TOP_READPAST -> """
                        SELECT TOP (:batch) id FROM %s WITH (UPDLOCK, ROWLOCK, READPAST)
                        WHERE status = 'COMPLETED' AND completed_at < :cutoff
                        ORDER BY completed_at, id
                        """.formatted(recordTable);
            };
        }
    }
}
