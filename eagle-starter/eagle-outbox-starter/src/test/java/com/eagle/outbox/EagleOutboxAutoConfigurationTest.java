package com.eagle.outbox;

import io.namastack.outbox.DefaultJdbcTableNameResolver;
import io.namastack.outbox.JdbcTableNameResolver;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.scheduling.config.IntervalTask;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@DisplayName("Outbox starter 自动装配与默认配置")
class EagleOutboxAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(EagleOutboxAutoConfiguration.class))
            .withBean(JdbcTableNameResolver.class, DefaultJdbcTableNameResolver::new)
            .withBean("outboxJdbcClient", JdbcClient.class, () -> mock(JdbcClient.class))
            .withBean("outboxTransactionTemplate", TransactionTemplate.class,
                    () -> new TransactionTemplate(mock(PlatformTransactionManager.class)));

    @Nested
    @DisplayName("自动装配条件与 Bean 注册")
    class AutoConfigurationWiring {

        @Test
        @DisplayName("缺少 Namastack 基础设施 Bean 时不装配 OutboxMaintenance")
        void shouldSkipWhenNamastackBeansMissing() {
            new ApplicationContextRunner()
                    .withConfiguration(AutoConfigurations.of(EagleOutboxAutoConfiguration.class))
                    .run(context -> assertThat(context).doesNotHaveBean(OutboxMaintenance.class));
        }

        @Test
        @DisplayName("即使未注册 Clock 和 DataSource Bean 也能正常装配 OutboxMaintenance")
        void shouldRegisterMaintenanceWithoutClockOrDataSource() {
            runner.run(context -> {
                assertThat(context).hasSingleBean(OutboxMaintenance.class);
                assertThat(context).hasSingleBean(OutboxRetentionProperties.class);
                OutboxRetentionProperties props = context.getBean(OutboxRetentionProperties.class);
                assertThat(props.completedAge()).isEqualTo(Duration.ofDays(7));
                assertThat(props.batchSize()).isEqualTo(1000);
                assertThat(props.interval()).isEqualTo(Duration.ofMinutes(1));
            });
        }

        @Test
        @DisplayName("允许使用方自定义 OutboxMaintenance 覆盖默认 Bean")
        void shouldBackOffWhenCustomOutboxMaintenanceExists() {
            OutboxMaintenance custom = new OutboxMaintenance(
                    mock(JdbcClient.class),
                    new TransactionTemplate(mock(PlatformTransactionManager.class)),
                    "custom_outbox_record",
                    new OutboxRetentionProperties(Duration.ofDays(3), 50, Duration.ofSeconds(30)),
                    Clock.fixed(Instant.parse("2026-12-01T00:00:00Z"), ZoneOffset.UTC));

            runner.withBean(OutboxMaintenance.class, () -> custom)
                    .run(context -> assertThat(context.getBean(OutboxMaintenance.class)).isSameAs(custom));
        }

        @Test
        @DisplayName("存在多个非 Primary DataSource 时不抛异常并回退默认方言")
        void shouldHandleMultipleDataSourcesGracefully() {
            runner.withBean("ds1", DataSource.class, () -> mock(DataSource.class))
                    .withBean("ds2", DataSource.class, () -> mock(DataSource.class))
                    .run(context -> assertThat(context).hasSingleBean(OutboxMaintenance.class));
        }

        @Test
        @DisplayName("识别 H2 数据源方言并应用自定义表名与保留配置")
        void shouldDetectH2DialectAndBindProperties() throws SQLException {
            DataSource h2DataSource = mock(DataSource.class);
            Connection connection = mock(Connection.class);
            DatabaseMetaData metaData = mock(DatabaseMetaData.class);
            when(h2DataSource.getConnection()).thenReturn(connection);
            when(connection.getMetaData()).thenReturn(metaData);
            when(metaData.getDatabaseProductName()).thenReturn("H2");

            new ApplicationContextRunner()
                    .withConfiguration(AutoConfigurations.of(EagleOutboxAutoConfiguration.class))
                    .withBean(JdbcTableNameResolver.class,
                            () -> new DefaultJdbcTableNameResolver(null, "svc_", "outbox_record",
                                    "outbox_instance", "outbox_partition"))
                    .withBean("outboxJdbcClient", JdbcClient.class, () -> mock(JdbcClient.class))
                    .withBean("outboxTransactionTemplate", TransactionTemplate.class,
                            () -> new TransactionTemplate(mock(PlatformTransactionManager.class)))
                    .withBean(DataSource.class, () -> h2DataSource)
                    .withPropertyValues(
                            "eagle.outbox.retention.completed-age=14d",
                            "eagle.outbox.retention.batch-size=250",
                            "eagle.outbox.retention.interval=45s")
                    .run(context -> {
                        OutboxMaintenance maintenance = context.getBean(OutboxMaintenance.class);
                        assertThat(maintenance).extracting("claimSql").asString()
                                .contains("svc_outbox_record")
                                .contains("FOR UPDATE")
                                .doesNotContain("SKIP LOCKED");

                        ScheduledTaskRegistrar registrar = new ScheduledTaskRegistrar();
                        maintenance.configureTasks(registrar);
                        assertThat(registrar.getFixedDelayTaskList())
                                .singleElement()
                                .satisfies(task -> {
                                    assertThat(task).isInstanceOf(IntervalTask.class);
                                    IntervalTask intervalTask = (IntervalTask) task;
                                    assertThat(intervalTask.getIntervalDuration()).isEqualTo(Duration.ofSeconds(45));
                                    assertThat(intervalTask.getInitialDelayDuration()).isEqualTo(Duration.ofSeconds(45));
                                });
                    });
        }
    }

    @Nested
    @DisplayName("EnvironmentPostProcessor 默认值")
    class DefaultsPostProcessor {

        @Test
        @DisplayName("注入 Modulith Outbox 模式与关闭自动建表默认值")
        void shouldProvideDefaultOutboxSettings() {
            MockEnvironment environment = new MockEnvironment();
            new EagleOutboxDefaults().postProcessEnvironment(environment, null);

            assertThat(environment.getProperty("spring.modulith.events.externalization.mode"))
                    .isEqualTo("outbox");
            assertThat(environment.getProperty("spring.modulith.events.jdbc.schema-initialization.enabled"))
                    .isEqualTo("false");
            assertThat(environment.getProperty("namastack.outbox.jdbc.schema-initialization.enabled"))
                    .isEqualTo("false");
        }

        @Test
        @DisplayName("默认值优先级最低，服务显式配置时以服务配置为准")
        void shouldYieldToExplicitConfiguration() {
            MockEnvironment environment = new MockEnvironment()
                    .withProperty("namastack.outbox.jdbc.schema-initialization.enabled", "true")
                    .withProperty("spring.modulith.events.externalization.mode", "broker");
            new EagleOutboxDefaults().postProcessEnvironment(environment, null);

            assertThat(environment.getProperty("namastack.outbox.jdbc.schema-initialization.enabled"))
                    .isEqualTo("true");
            assertThat(environment.getProperty("spring.modulith.events.externalization.mode"))
                    .isEqualTo("broker");
        }
    }
}
