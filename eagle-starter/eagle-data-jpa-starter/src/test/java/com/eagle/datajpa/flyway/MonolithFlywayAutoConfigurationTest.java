package com.eagle.datajpa.flyway;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.resource.LoadableResource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.flyway.autoconfigure.FlywayMigrationStrategy;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class MonolithFlywayAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(MonolithFlywayAutoConfiguration.class));

    @Test
    @DisplayName("非 monolith 模式不应激活多模块 Flyway 自动装配")
    void shouldNotActivateWhenMicroserviceMode() {
        contextRunner
                .withPropertyValues("eagle.deployment.mode=microservice")
                .run(context -> assertThat(context).doesNotHaveBean(FlywayMigrationStrategy.class));
    }

    @Test
    @DisplayName("monolith 模式应自动发现并按模块独立历史表执行同库幂等迁移")
    void shouldDiscoverModulesAndMigrateIdempotentlyIntoSingleSchema() throws Exception {
        contextRunner
                .withPropertyValues("eagle.deployment.mode=monolith")
                .run(context -> assertThat(context).hasSingleBean(FlywayMigrationStrategy.class));

        List<String> discovered = MonolithFlywayAutoConfiguration.discoverModules(
                MonolithFlywayAutoConfigurationTest.class.getClassLoader());
        assertThat(discovered).containsExactly("test_auth", "test_system");

        DriverManagerDataSource dataSource = new DriverManagerDataSource(
                "jdbc:h2:mem:flyway_monolith_test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
                "sa",
                "");
        Flyway flyway = Flyway.configure().dataSource(dataSource).load();

        MonolithFlywayAutoConfiguration autoConfig = new MonolithFlywayAutoConfiguration();
        autoConfig.monolithFlywayMigrationStrategy().migrate(flyway);

        List<String> tables = new ArrayList<>();
        try (Connection conn = dataSource.getConnection();
             ResultSet rs = conn.getMetaData().getTables(null, "PUBLIC", "%", new String[]{"TABLE"})) {
            while (rs.next()) {
                tables.add(rs.getString("TABLE_NAME").toLowerCase());
            }
        }
        assertThat(tables).contains(
                "test_auth_account",
                "test_system_user",
                "eagle_audit_log",
                "flyway_schema_history_test_auth",
                "flyway_schema_history_test_system");
        assertThat(tables).doesNotContain("should_not_exist");
    }

    @Test
    @DisplayName("discoverModules 应将 auth 排在首位并忽略非模块路径与 monolith 目录")
    void shouldOrderAuthFirstAndHandleResourceProviderMetadata() throws Exception {
        Path tempRoot = Files.createTempDirectory("flyway-order-test");
        Files.createDirectories(tempRoot.resolve("db/migration/zebra"));
        Files.createDirectories(tempRoot.resolve("db/migration/auth"));
        Files.createDirectories(tempRoot.resolve("db/migration/monolith"));
        Files.writeString(tempRoot.resolve("db/migration/zebra/V1__z.sql"), "select 1;");
        Files.writeString(tempRoot.resolve("db/migration/auth/V1__a.sql"), "select 1;");
        Files.writeString(tempRoot.resolve("db/migration/monolith/V1__m.sql"), "select 1;");

        try (URLClassLoader isolated = new URLClassLoader(new URL[]{tempRoot.toUri().toURL()}, null)) {
            List<String> modules = MonolithFlywayAutoConfiguration.discoverModules(isolated);
            assertThat(modules).containsExactly("auth", "zebra");
        }

        assertThat(MonolithFlywayAutoConfiguration.extractModuleName(new ByteArrayResource(new byte[0])))
                .isNull();

        IdempotentSharedTableResourceProvider provider =
                new IdempotentSharedTableResourceProvider("test_system", true);
        LoadableResource byRelative = provider.getResource("db/migration/test_system/V1__init.sql");
        assertThat(byRelative).isNotNull();
        assertThat(byRelative.getAbsolutePath()).isEqualTo("db/migration/test_system/V1__init.sql");
        assertThat(byRelative.getAbsolutePathOnDisk()).isEmpty();
        assertThat(byRelative.getRelativePath()).isEqualTo("db/migration/test_system/V1__init.sql");
        assertThat(provider.getResources("V", new String[]{".sql"})).hasSize(1);
        assertThat(provider.getResources("X", new String[]{".sql"})).isEmpty();
        try (var reader = byRelative.read()) {
            char[] buf = new char[2048];
            int len = reader.read(buf);
            String sql = new String(buf, 0, len);
            assertThat(sql).containsIgnoringCase("create table if not exists eagle_audit_log");
            assertThat(sql).containsIgnoringCase("create index if not exists idx_audit_log_occurred_at");
        }
        assertThat(IdempotentSharedTableResourceProvider.normalizeSharedDdl(
                "CREATE TABLE eagle_audit_log (id int);" + System.lineSeparator()
                        + "CREATE INDEX idx_audit_log_module ON eagle_audit_log(id);" + System.lineSeparator()
                        + "CREATE TABLE event_publication (id uuid);" + System.lineSeparator()
                        + "CREATE INDEX event_publication_by_completion_date_idx ON event_publication(id);"
                        + System.lineSeparator()
                        + "CREATE TABLE outbox_record (id varchar(64));" + System.lineSeparator()
                        + "CREATE TABLE outbox_instance (instance_id varchar(64));" + System.lineSeparator()
                        + "CREATE TABLE outbox_partition (partition_number int);" + System.lineSeparator()
                        + "CREATE INDEX idx_outbox_status ON outbox_record(id);"))
                .contains("create table if not exists eagle_audit_log")
                .contains("create index if not exists idx_audit_log_module")
                .contains("create table if not exists event_publication")
                .contains("create index if not exists event_publication_by_completion_date_idx")
                .contains("create table if not exists outbox_record")
                .contains("create table if not exists outbox_instance")
                .contains("create table if not exists outbox_partition")
                .contains("create index if not exists idx_outbox_status");
        assertThat("ok".getBytes(StandardCharsets.UTF_8)).hasSize(2);
    }
}
