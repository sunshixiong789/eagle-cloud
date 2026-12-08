package com.eagle.monolith.flyway;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import javax.sql.DataSource;
import java.util.Objects;

/**
 * 单库单 {@code public} schema 多模块 Flyway 迁移配置。
 *
 * <p>在同一 {@link DataSource} 的默认 schema 上按顺序为 {@code auth} 与 {@code system}
 * 分别执行各自迁移脚本与独立历史表（{@code flyway_schema_history_auth}、
 * {@code flyway_schema_history_system}），避免双模块 {@code V1}/{@code V202612030002}
 * 版本号冲突以及共享表 {@code eagle_audit_log} 重复建表失败。
 */
@Configuration(proxyBeanMethods = false)
public class MonolithFlywayConfiguration {

    static final String AUTH_HISTORY_TABLE = "flyway_schema_history_auth";
    static final String SYSTEM_HISTORY_TABLE = "flyway_schema_history_system";

    /**
     * 按 {@code auth -> system} 顺序在同一 {@code public} schema 执行独立历史的迁移策略。
     *
     * @return FlywayMigrationStrategy
     */
    @Bean
    public FlywayMigrationStrategy monolithFlywayMigrationStrategy() {
        return flyway -> {
            DataSource dataSource = Objects.requireNonNull(
                    flyway.getConfiguration().getDataSource(),
                    "Flyway DataSource must not be null");
            String defaultSchema = flyway.getConfiguration().getDefaultSchema();
            migrateModule(dataSource, defaultSchema, "auth", AUTH_HISTORY_TABLE, false, false);
            migrateModule(dataSource, defaultSchema, "system", SYSTEM_HISTORY_TABLE, true, true);
        };
    }

    static void migrateModule(DataSource dataSource,
                              String defaultSchema,
                              String module,
                              String historyTable,
                              boolean normalizeSharedTables,
                              boolean baselineNonEmptySchema) {
        FluentConfiguration config = Flyway.configure()
                .dataSource(dataSource)
                .table(historyTable)
                .locations(new String[0])
                .resourceProvider(new IdempotentSharedTableResourceProvider(module, normalizeSharedTables))
                .baselineOnMigrate(baselineNonEmptySchema);
        if (baselineNonEmptySchema) {
            config.baselineVersion("0");
        }
        if (defaultSchema != null && !defaultSchema.isBlank()) {
            config.defaultSchema(defaultSchema);
        }
        config.load().migrate();
    }
}
