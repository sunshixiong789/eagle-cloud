package com.eagle.outbox;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;

class OutboxMaintenance implements MeterBinder {

    private final JdbcClient jdbc;
    private final String purgeSql;
    private final String oldestSql;
    private final OutboxRetentionProperties retention;

    OutboxMaintenance(JdbcClient jdbc, String recordTable, OutboxRetentionProperties retention) {
        this.jdbc = jdbc;
        this.retention = retention;
        // 多实例共用一张表，单条语句认领并删除一批，避免争用或长事务。
        this.purgeSql = """
                DELETE FROM %1$s WHERE id IN (
                    SELECT id FROM %1$s
                    WHERE status = 'COMPLETED' AND completed_at < now() - :age * interval '1 millisecond'
                    ORDER BY completed_at, id LIMIT :batch FOR UPDATE SKIP LOCKED
                )
                """.formatted(recordTable);
        this.oldestSql = """
                SELECT coalesce(extract(epoch FROM now() - min(created_at)), 0)
                FROM %s WHERE status = 'NEW'
                """.formatted(recordTable);
    }

    @Scheduled(fixedDelayString = "${eagle.outbox.retention.interval:PT1M}",
            initialDelayString = "${eagle.outbox.retention.interval:PT1M}")
    void purgeCompleted() {
        jdbc.sql(purgeSql).param("age", retention.completedAge().toMillis())
                .param("batch", retention.batchSize()).update();
    }

    @Override
    public void bindTo(MeterRegistry registry) {
        Gauge.builder("eagle.outbox.oldest.pending", this,
                        maintenance -> maintenance.jdbc.sql(oldestSql).query(Double.class).single())
                .baseUnit("seconds")
                .description("Age of the oldest outstanding Outbox record")
                .register(registry);
    }
}
