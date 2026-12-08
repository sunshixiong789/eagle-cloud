package com.eagle.monolith.flyway;

import org.flywaydb.core.api.resource.LoadableResource;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.Reader;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.Collection;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("单库 public schema 多模块 Flyway 资源加载")
class IdempotentSharedTableResourceProviderTest {

    @Test
    @DisplayName("auth 模块按原样加载且保留历史脚本")
    void shouldLoadAuthMigrationsWithoutModification() throws IOException {
        IdempotentSharedTableResourceProvider provider =
                new IdempotentSharedTableResourceProvider("auth", false);

        Collection<LoadableResource> resources = provider.getResources("V", new String[]{".sql"});
        assertThat(resources).extracting(LoadableResource::getFilename)
                .contains("V1__create_business_tables.sql", "V2__create_oauth2_tables.sql");

        LoadableResource v1 = provider.getResource("V1__create_business_tables.sql");
        assertThat(v1).isNotNull();
        String sql = readAll(v1);
        assertThat(sql).contains("create table auth_account");
        assertThat(sql).contains("create table eagle_audit_log");
        assertThat(sql).doesNotContain("create table if not exists eagle_audit_log");
    }

    @Test
    @DisplayName("system 模块仅对共享表 eagle_audit_log 及其索引做 IF NOT EXISTS 幂等改写")
    void shouldNormalizeSharedAuditLogDdlInSystemMigrations() throws IOException {
        IdempotentSharedTableResourceProvider provider =
                new IdempotentSharedTableResourceProvider("system", true);

        Collection<LoadableResource> resources = provider.getResources("V", new String[]{".sql"});
        assertThat(resources).extracting(LoadableResource::getFilename)
                .contains("V1__create_business_tables.sql", "V202612030002__create_account_lifecycle.sql");

        LoadableResource v1 = provider.getResource("V1__create_business_tables.sql");
        assertThat(v1).isNotNull();
        String sql = readAll(v1);
        assertThat(sql).contains("create table if not exists eagle_audit_log");
        assertThat(sql).contains("create index if not exists idx_audit_log_occurred_at");
        assertThat(sql).contains("create index if not exists idx_audit_log_operator");
        assertThat(sql).contains("create index if not exists idx_audit_log_module");
        // 不得误改其他业务表
        assertThat(sql).contains("create table sys_user (");
        assertThat(sql).doesNotContain("create table if not exists sys_user");
        assertThat(provider.getResource("missing.sql")).isNull();
    }

    @Test
    @DisplayName("在真实 Flyway 引擎上同库执行双模块迁移与幂等共享表建表")
    void shouldExecuteDualModuleMigrationsAgainstSingleSchemaWithSeparateHistoryTables() throws Exception {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:monolith_flyway_test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
        dataSource.setUser("sa");
        dataSource.setPassword("");

        MonolithFlywayConfiguration.migrateModule(
                dataSource, "PUBLIC", "test_auth", MonolithFlywayConfiguration.AUTH_HISTORY_TABLE, false, false);
        MonolithFlywayConfiguration.migrateModule(
                dataSource, "PUBLIC", "test_system", MonolithFlywayConfiguration.SYSTEM_HISTORY_TABLE, true, true);
        // 重复迁移应幂等且无报错
        MonolithFlywayConfiguration.migrateModule(
                dataSource, "PUBLIC", "test_system", MonolithFlywayConfiguration.SYSTEM_HISTORY_TABLE, true, true);

        try (Connection conn = dataSource.getConnection(); Statement stmt = conn.createStatement()) {
            assertTableExists(stmt, "MOD_AUTH_SAMPLE");
            assertTableExists(stmt, "MOD_SYSTEM_SAMPLE");
            assertTableExists(stmt, "EAGLE_AUDIT_LOG");
            assertTableExists(stmt, "flyway_schema_history_auth");
            assertTableExists(stmt, "flyway_schema_history_system");
        }
    }

    private static void assertTableExists(Statement stmt, String tableName) throws Exception {
        try (ResultSet rs = stmt.executeQuery(
                "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE UPPER(TABLE_NAME) = '"
                        + tableName.toUpperCase() + "'")) {
            assertThat(rs.next()).isTrue();
            assertThat(rs.getInt(1)).isGreaterThanOrEqualTo(1);
        }
    }

    private static String readAll(LoadableResource resource) throws IOException {
        StringBuilder sb = new StringBuilder();
        try (Reader reader = resource.read()) {
            char[] buf = new char[1024];
            int len;
            while ((len = reader.read(buf)) != -1) {
                sb.append(buf, 0, len);
            }
        }
        return sb.toString();
    }
}
