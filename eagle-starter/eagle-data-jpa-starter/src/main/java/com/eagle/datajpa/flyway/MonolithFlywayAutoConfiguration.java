package com.eagle.datajpa.flyway;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.context.annotation.Bean;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import javax.sql.DataSource;
import java.io.IOException;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * 单体模式（{@code eagle.deployment.mode=monolith}）单库单 {@code public} schema 多模块 Flyway 自动发现装配。
 *
 * <p>自动扫描类路径下所有 {@code classpath*:db/migration/*&#47;*.sql} 模块目录（忽略 {@code monolith}），
 * 按 {@code auth} 优先、其余模块字典序依次在默认 schema 上执行独立历史表（{@code flyway_schema_history_<module>}）
 * 的 Flyway 迁移，避免多服务版本号冲突与公共审计表 {@code eagle_audit_log} 重复建表失败。
 */
@AutoConfiguration
@ConditionalOnClass({Flyway.class, FlywayMigrationStrategy.class})
@ConditionalOnProperty(prefix = "eagle.deployment", name = "mode", havingValue = "monolith")
public class MonolithFlywayAutoConfiguration {

    private static final String MIGRATION_SCAN_PATTERN = "classpath*:db/migration/*/*.sql";
    private static final String MIGRATION_MARKER = "/db/migration/";
    private static final String MONOLITH_DIR = "monolith";
    private static final String AUTH_MODULE = "auth";

    /**
     * 按约定自动发现并执行多模块独立历史迁移策略。
     *
     * @return FlywayMigrationStrategy
     */
    @Bean
    @ConditionalOnMissingBean
    public FlywayMigrationStrategy monolithFlywayMigrationStrategy() {
        return flyway -> {
            DataSource dataSource = Objects.requireNonNull(
                    flyway.getConfiguration().getDataSource(),
                    "Flyway DataSource must not be null");
            String defaultSchema = flyway.getConfiguration().getDefaultSchema();
            ClassLoader classLoader = Objects.requireNonNullElseGet(
                    MonolithFlywayAutoConfiguration.class.getClassLoader(),
                    Thread.currentThread()::getContextClassLoader);
            List<String> modules = discoverModules(classLoader);
            if (modules.isEmpty()) {
                flyway.migrate();
                return;
            }
            for (int i = 0; i < modules.size(); i++) {
                String module = modules.get(i);
                boolean subsequent = i > 0;
                migrateModule(
                        dataSource,
                        defaultSchema,
                        module,
                        "flyway_schema_history_" + module,
                        subsequent,
                        subsequent,
                        classLoader);
            }
        };
    }

    static List<String> discoverModules(ClassLoader classLoader) {
        PathMatchingResourcePatternResolver resolver = new PathMatchingResourcePatternResolver(classLoader);
        Resource[] resources;
        try {
            resources = resolver.getResources(MIGRATION_SCAN_PATTERN);
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to scan classpath Flyway module directories", ex);
        }

        Set<String> modules = new LinkedHashSet<>();
        for (Resource resource : resources) {
            String module = extractModuleName(resource);
            if (module != null && !module.isBlank() && !MONOLITH_DIR.equals(module)) {
                modules.add(module);
            }
        }
        return modules.stream()
                .sorted(Comparator.comparing((String module) -> !AUTH_MODULE.equals(module))
                        .thenComparing(Comparator.naturalOrder()))
                .toList();
    }

    static @Nullable String extractModuleName(Resource resource) {
        try {
            String url = resource.getURL().toString().replace('\\', '/');
            int markerIndex = url.lastIndexOf(MIGRATION_MARKER);
            if (markerIndex < 0) {
                return null;
            }
            String afterMarker = url.substring(markerIndex + MIGRATION_MARKER.length());
            int slashIndex = afterMarker.indexOf('/');
            if (slashIndex <= 0) {
                return null;
            }
            return afterMarker.substring(0, slashIndex);
        } catch (IOException ex) {
            return null;
        }
    }

    static void migrateModule(DataSource dataSource,
                              @Nullable String defaultSchema,
                              String module,
                              String historyTable,
                              boolean normalizeSharedTables,
                              boolean baselineNonEmptySchema,
                              ClassLoader classLoader) {
        FluentConfiguration config = Flyway.configure()
                .dataSource(dataSource)
                .table(historyTable)
                .locations(new String[0])
                .resourceProvider(new IdempotentSharedTableResourceProvider(module, normalizeSharedTables, classLoader))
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
