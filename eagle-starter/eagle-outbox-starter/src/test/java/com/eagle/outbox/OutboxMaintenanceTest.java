package com.eagle.outbox;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataRetrievalFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

import javax.sql.DataSource;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@DisplayName("OutboxMaintenance 保留清理与指标")
class OutboxMaintenanceTest {

    private static final Instant NOW = Instant.parse("2026-12-03T12:00:00Z");
    private static final Clock FIXED_CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    private static final TransactionOperations IMMEDIATE_TX = new TransactionOperations() {
        @Override
        public <T> T execute(TransactionCallback<T> action) {
            return action.doInTransaction(mock(TransactionStatus.class));
        }
    };

    @Nested
    @DisplayName("分批清理已完成记录")
    class PurgeCompleted {

        @Test
        @DisplayName("存在多批过期记录时连续排空并在不足一批时停止，同时累计清理指标")
        void shouldDrainAndCountBatchesWhenLastBatchIsPartial() {
            JdbcClient jdbc = mock(JdbcClient.class);
            JdbcClient.StatementSpec claimSpec = mock(JdbcClient.StatementSpec.class);
            JdbcClient.MappedQuerySpec<String> claimQuery = mock();
            JdbcClient.StatementSpec purgeSpec = mock(JdbcClient.StatementSpec.class);

            when(jdbc.sql(anyString())).thenAnswer(invocation -> {
                String sql = invocation.getArgument(0);
                return sql.startsWith("SELECT id") ? claimSpec : purgeSpec;
            });
            when(claimSpec.param(anyString(), any())).thenReturn(claimSpec);
            when(claimSpec.query(String.class)).thenReturn(claimQuery);
            when(claimQuery.list())
                    .thenReturn(List.of("id-1", "id-2"))
                    .thenReturn(List.of("id-3"));
            when(purgeSpec.param(anyString(), any())).thenReturn(purgeSpec);
            when(purgeSpec.update()).thenReturn(2, 1);

            var props = new OutboxRetentionProperties(Duration.ofDays(7), 2, Duration.ofMinutes(1));
            var maintenance = new OutboxMaintenance(jdbc, IMMEDIATE_TX, "outbox_record", props, FIXED_CLOCK);

            var registry = new SimpleMeterRegistry();
            try {
                maintenance.bindTo(registry);

                maintenance.purgeCompleted();

                assertThat(registry.get("eagle.outbox.retention.purged").functionCounter().count())
                        .isEqualTo(3.0);
                var statements = ArgumentCaptor.forClass(String.class);
                verify(jdbc, times(4)).sql(statements.capture());
                assertThat(statements.getAllValues().getFirst()).contains("SELECT id FROM outbox_record",
                        "status = 'COMPLETED'", "completed_at < :cutoff", "ORDER BY completed_at, id");
                assertThat(statements.getAllValues().get(1)).contains("DELETE FROM outbox_record",
                        "id IN (:ids)", "status = 'COMPLETED'");
                verify(claimSpec, times(2)).param("cutoff", Timestamp.from(NOW.minus(Duration.ofDays(7))));
                verify(claimSpec, times(2)).param("batch", 2);
                verify(purgeSpec).param("ids", List.of("id-1", "id-2"));
                verify(purgeSpec).param("ids", List.of("id-3"));
                verify(purgeSpec, times(2)).update();
            } finally {
                registry.close();
            }
        }

        @Test
        @DisplayName("事务没有返回删除数时结束本轮且清理计数保持为零")
        void shouldStopWithoutCountingWhenTransactionReturnsNoResult() {
            JdbcClient jdbc = mock(JdbcClient.class);
            TransactionOperations transaction = mock(TransactionOperations.class);
            when(transaction.execute(any())).thenReturn(null);
            var props = new OutboxRetentionProperties(Duration.ofDays(7), 2, Duration.ofMinutes(1));
            var maintenance = new OutboxMaintenance(jdbc, transaction, "outbox_record", props, FIXED_CLOCK);

            var registry = new SimpleMeterRegistry();
            try {
                maintenance.bindTo(registry);

                maintenance.purgeCompleted();

                verify(transaction).execute(any());
                verifyNoInteractions(jdbc);
                assertThat(registry.get("eagle.outbox.retention.purged").functionCounter().count()).isZero();
            } finally {
                registry.close();
            }
        }

        @Test
        @DisplayName("认领结果为空时不执行 DELETE")
        void shouldSkipDeleteWhenNothingClaimed() {
            JdbcClient jdbc = mock(JdbcClient.class);
            JdbcClient.StatementSpec claimSpec = mock(JdbcClient.StatementSpec.class);
            JdbcClient.MappedQuerySpec<String> claimQuery = mock();
            when(jdbc.sql(anyString())).thenReturn(claimSpec);
            when(claimSpec.param(anyString(), any())).thenReturn(claimSpec);
            when(claimSpec.query(String.class)).thenReturn(claimQuery);
            when(claimQuery.list()).thenReturn(List.of());

            var props = new OutboxRetentionProperties(Duration.ofDays(7), 100, Duration.ofMinutes(1));
            var maintenance = new OutboxMaintenance(jdbc, IMMEDIATE_TX, "outbox_record", props, FIXED_CLOCK);

            maintenance.purgeCompleted();

            verify(claimSpec, never()).update();
        }

        @Test
        @DisplayName("持续满批时受单轮上限约束并安全终止")
        void shouldStopAtMaxBatchesPerRun() {
            JdbcClient jdbc = mock(JdbcClient.class);
            JdbcClient.StatementSpec claimSpec = mock(JdbcClient.StatementSpec.class);
            JdbcClient.MappedQuerySpec<String> claimQuery = mock();
            JdbcClient.StatementSpec purgeSpec = mock(JdbcClient.StatementSpec.class);

            when(jdbc.sql(anyString())).thenAnswer(invocation -> {
                String sql = invocation.getArgument(0);
                return sql.startsWith("SELECT id") ? claimSpec : purgeSpec;
            });
            when(claimSpec.param(anyString(), any())).thenReturn(claimSpec);
            when(claimSpec.query(String.class)).thenReturn(claimQuery);
            when(claimQuery.list()).thenReturn(List.of("id-1"));
            when(purgeSpec.param(anyString(), any())).thenReturn(purgeSpec);
            when(purgeSpec.update()).thenReturn(1);

            var props = new OutboxRetentionProperties(Duration.ofDays(7), 1, Duration.ofMinutes(1));
            var maintenance = new OutboxMaintenance(jdbc, IMMEDIATE_TX, "outbox_record", props, FIXED_CLOCK);

            var registry = new SimpleMeterRegistry();
            try {
                maintenance.bindTo(registry);
                maintenance.purgeCompleted();

                verify(purgeSpec, times(OutboxMaintenance.MAX_BATCHES_PER_RUN)).update();
                assertThat(registry.get("eagle.outbox.retention.purged").functionCounter().count())
                        .isEqualTo(OutboxMaintenance.MAX_BATCHES_PER_RUN);
            } finally {
                registry.close();
            }
        }

        @Test
        @DisplayName("数据库异常时记录日志且不向外抛出打断调度")
        void shouldSwallowDataAccessExceptionAndKeepAlreadyPurgedCount() {
            JdbcClient jdbc = mock(JdbcClient.class);
            JdbcClient.StatementSpec claimSpec = mock(JdbcClient.StatementSpec.class);
            JdbcClient.MappedQuerySpec<String> claimQuery = mock();
            JdbcClient.StatementSpec purgeSpec = mock(JdbcClient.StatementSpec.class);

            when(jdbc.sql(anyString())).thenAnswer(invocation -> {
                String sql = invocation.getArgument(0);
                return sql.startsWith("SELECT id") ? claimSpec : purgeSpec;
            });
            when(claimSpec.param(anyString(), any())).thenReturn(claimSpec);
            when(claimSpec.query(String.class)).thenReturn(claimQuery);
            when(claimQuery.list())
                    .thenReturn(List.of("id-1"))
                    .thenThrow(new DataRetrievalFailureException("db down"));
            when(purgeSpec.param(anyString(), any())).thenReturn(purgeSpec);
            when(purgeSpec.update()).thenReturn(1);

            var props = new OutboxRetentionProperties(Duration.ofDays(7), 1, Duration.ofMinutes(1));
            var maintenance = new OutboxMaintenance(jdbc, IMMEDIATE_TX, "outbox_record", props, FIXED_CLOCK);

            var registry = new SimpleMeterRegistry();
            try {
                maintenance.bindTo(registry);
                assertThatCode(maintenance::purgeCompleted).doesNotThrowAnyException();
                assertThat(registry.get("eagle.outbox.retention.purged").functionCounter().count())
                        .isEqualTo(1.0);
            } finally {
                registry.close();
            }
        }
    }

    @Nested
    @DisplayName("最老待投递延迟指标")
    class OldestPendingMetric {

        @Test
        @DisplayName("存在 NEW 记录时按注入 Clock 计算秒级延迟，未来时间钳位为 0")
        void shouldComputePendingAgeAndClampNegativeValues() {
            JdbcClient jdbc = mock(JdbcClient.class);
            JdbcClient.StatementSpec spec = mock(JdbcClient.StatementSpec.class);
            JdbcClient.MappedQuerySpec<Timestamp> query = mock();
            when(jdbc.sql(anyString())).thenReturn(spec);
            when(spec.query(Timestamp.class)).thenReturn(query);
            when(query.optional())
                    .thenReturn(Optional.of(Timestamp.from(NOW.minusMillis(45_500))))
                    .thenReturn(Optional.of(Timestamp.from(NOW.plusSeconds(10))))
                    .thenReturn(Optional.empty());

            var props = new OutboxRetentionProperties(Duration.ofDays(7), 100, Duration.ofMinutes(1));
            var maintenance = new OutboxMaintenance(jdbc, IMMEDIATE_TX, "outbox_record", props, FIXED_CLOCK);

            var registry = new SimpleMeterRegistry();
            try {
                maintenance.bindTo(registry);
                var gauge = registry.get("eagle.outbox.oldest.pending").gauge();

                assertThat(gauge.value()).isEqualTo(45.5);
                assertThat(registry.get("eagle.outbox.last.success").gauge().value()).isEqualTo(NOW.getEpochSecond());
                assertThat(registry.get("eagle.outbox.sample.failures").functionCounter().count()).isZero();
                assertThat(gauge.value()).isZero();
                assertThat(gauge.value()).isZero();
            } finally {
                registry.close();
            }
        }

        @Test
        @DisplayName("查询数据库异常时返回 NaN 而不中断 Prometheus 指标抓取")
        void shouldReturnNaNWhenQueryFails() {
            JdbcClient jdbc = mock(JdbcClient.class);
            JdbcClient.StatementSpec spec = mock(JdbcClient.StatementSpec.class);
            JdbcClient.MappedQuerySpec<Timestamp> query = mock();
            when(jdbc.sql(anyString())).thenReturn(spec);
            when(spec.query(Timestamp.class)).thenReturn(query);
            when(query.optional()).thenThrow(new DataRetrievalFailureException("connection refused"));

            var props = new OutboxRetentionProperties(Duration.ofDays(7), 100, Duration.ofMinutes(1));
            var maintenance = new OutboxMaintenance(jdbc, IMMEDIATE_TX, "outbox_record", props, FIXED_CLOCK);

            var registry = new SimpleMeterRegistry();
            try {
                maintenance.bindTo(registry);
                assertThat(registry.get("eagle.outbox.oldest.pending").gauge().value()).isNaN();
                assertThat(registry.get("eagle.outbox.last.success").gauge().value()).isZero();
                assertThat(registry.get("eagle.outbox.sample.failures").functionCounter().count()).isEqualTo(1);
            } finally {
                registry.close();
            }
        }

        @Test
        @DisplayName("按 Prometheus 字典序先读 last.success 再读 oldest.pending 应共享单次采样且首抓不为零")
        void shouldShareSingleSampleWhenScrapedInAlphabeticalOrder() {
            JdbcClient jdbc = mock(JdbcClient.class);
            JdbcClient.StatementSpec spec = mock(JdbcClient.StatementSpec.class);
            JdbcClient.MappedQuerySpec<Timestamp> query = mock();
            when(jdbc.sql(anyString())).thenReturn(spec);
            when(spec.query(Timestamp.class)).thenReturn(query);
            when(query.optional()).thenReturn(Optional.of(Timestamp.from(NOW.minusSeconds(12))));

            var props = new OutboxRetentionProperties(Duration.ofDays(7), 100, Duration.ofMinutes(1));
            var maintenance = new OutboxMaintenance(jdbc, IMMEDIATE_TX, "outbox_record", props, FIXED_CLOCK);

            var registry = new SimpleMeterRegistry();
            try {
                maintenance.bindTo(registry);
                assertThat(registry.get("eagle.outbox.last.success").gauge().value()).isEqualTo(NOW.getEpochSecond());
                assertThat(registry.get("eagle.outbox.oldest.pending").gauge().value()).isEqualTo(12.0);
                verify(jdbc, times(1)).sql(anyString());
            } finally {
                registry.close();
            }
        }
    }

    @Nested
    @DisplayName("数据库方言识别")
    class DialectDetection {

        @Test
        @DisplayName("按数据库产品名生成对应的认领 SQL，异常或空数据源回退默认方言")
        void shouldSelectDialectSqlAndHandleFallback() throws SQLException {
            assertThat(OutboxMaintenance.Dialect.fromDatabaseProductName("PostgreSQL").claimSql("outbox_record"))
                    .contains("LIMIT :batch FOR UPDATE SKIP LOCKED");
            assertThat(OutboxMaintenance.Dialect.fromDatabaseProductName("MySQL").claimSql("outbox_record"))
                    .contains("LIMIT :batch FOR UPDATE SKIP LOCKED");
            assertThat(OutboxMaintenance.Dialect.fromDatabaseProductName("H2").claimSql("outbox_record"))
                    .contains("LIMIT :batch FOR UPDATE")
                    .doesNotContain("SKIP LOCKED");
            assertThat(OutboxMaintenance.Dialect.fromDatabaseProductName("Oracle").claimSql("outbox_record"))
                    .contains("FETCH FIRST :batch ROWS ONLY FOR UPDATE SKIP LOCKED");
            assertThat(OutboxMaintenance.Dialect.fromDatabaseProductName("Microsoft SQL Server").claimSql("outbox_record"))
                    .contains("SELECT TOP (:batch) id FROM outbox_record WITH (UPDLOCK, ROWLOCK, READPAST)");
            assertThat(OutboxMaintenance.Dialect.fromDatabaseProductName(null))
                    .isEqualTo(OutboxMaintenance.Dialect.LIMIT_SKIP_LOCKED);

            assertThat(OutboxMaintenance.detectDialect(null))
                    .isEqualTo(OutboxMaintenance.Dialect.LIMIT_SKIP_LOCKED);

            DataSource failingDs = mock(DataSource.class);
            when(failingDs.getConnection()).thenThrow(new SQLException("boom"));
            assertThat(OutboxMaintenance.detectDialect(failingDs))
                    .isEqualTo(OutboxMaintenance.Dialect.LIMIT_SKIP_LOCKED);
        }
    }
    @Test
    @DisplayName("托管归档不注册直接清理且禁止手工绕过")
    void shouldSkipDirectPurgeWhenOwnerManagesRetention() {
        var jdbc = mock(JdbcClient.class);
        var tasks = mock(org.springframework.scheduling.config.ScheduledTaskRegistrar.class);
        var policy = new OutboxRetentionProperties(Duration.ofDays(7), 100, Duration.ofMinutes(1),
                OutboxRetentionProperties.Mode.MANAGED);
        var maintenance = new OutboxMaintenance(jdbc, mock(TransactionOperations.class),
                "outbox_record", policy, Clock.systemUTC());
        maintenance.configureTasks(tasks);
        maintenance.purgeCompleted();
        verifyNoInteractions(jdbc, tasks);
    }
}
