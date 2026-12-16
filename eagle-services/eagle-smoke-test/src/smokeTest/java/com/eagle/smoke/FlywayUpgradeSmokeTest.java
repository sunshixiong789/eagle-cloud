package com.eagle.smoke;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipFile;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("真实 PostgreSQL 上的历史库升级")
class FlywayUpgradeSmokeTest {

    private static final String MIGRATION_PREFIX = "BOOT-INF/classes/db/migration/";

    @AutoClose
    private static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer(DockerImageName.parse("postgres:16-alpine"));

    @BeforeAll
    static void startPostgres() {
        POSTGRES.start();
        System.out.printf("EAGLE_PROBE %s %s%n", System.getenv("EAGLE_CANDIDATE_SHA"),
                System.getenv("EAGLE_CANDIDATE_RUN"));
    }

    @Test
    @DisplayName("历史库升级时补齐业务租户角色，仅把 Owner 原有的平台 admin 替换为本租户 admin")
    void shouldRepairExistingOwnerRolesWhenUpgradingSingleTenantData(@TempDir Path migrations) throws Exception {
        extractMigrations("system", migrations);
        String schema = "tenant_role_upgrade";
        flyway(schema, migrations).target("202612101400").load().migrate();
        try (var connection = connect(schema); var sql = connection.createStatement()) {
            sql.executeUpdate("""
                    insert into sys_tenant (tenant_id, name, status, create_time, version)
                    values ('acme', 'Acme', 'ACTIVE', now(), 0), ('empty', 'Empty', 'ACTIVE', now(), 0)
                    """);
            sql.executeUpdate("""
                    insert into sys_role (id, tenant_id, role_code, role_name, sort_order, data_scope,
                                          role_type, status, create_time, version) values
                    (101,'0','admin','平台管理员',1,'ALL','SYSTEM','NORMAL',now(),0),
                    (102,'acme','admin','原有管理员',1,'ALL','SYSTEM','NORMAL',now(),0),
                    (103,'acme','editor','编辑',3,'SELF','BUSINESS','NORMAL',now(),0)
                    """);
            sql.executeUpdate("""
                    insert into sys_tenant_member (id, tenant_id, account_id, status, owner, joined_at, create_time)
                    values (11,'acme',71,'ACTIVE',true,now(),now()), (12,'acme',72,'ACTIVE',true,now(),now()),
                           (13,'acme',73,'ACTIVE',false,now(),now()), (14,'acme',74,'ACTIVE',true,now(),now())
                    """);
            sql.executeUpdate("insert into sys_tenant_member_role values (11,101),(11,102),(11,103),(13,103),(14,101)");
        }
        Flyway latest = flyway(schema, migrations).load();
        latest.migrate();
        latest.validate();
        try (var connection = connect(schema)) {
            assertThat(query(connection, "select tenant_id || ':' || role_code from sys_role order by 1"))
                    .containsExactly("0:admin", "acme:admin", "acme:editor", "acme:user", "empty:admin", "empty:user");
            assertThat(query(connection, "select member_id || ':' || role_id from sys_tenant_member_role order by 1"))
                    .containsExactly("11:102", "11:103", "13:103", "14:102");
        }
        assertThat(latest.migrate().migrationsExecuted).isZero();
    }

    @Test
    @DisplayName("Auth 从版本 2 升级后保留账号和会话，移除已下线授权类型并为交互式客户端补充 tenant_switch")
    void shouldUpgradeAuthWithHistoricalClientsAndSession(@TempDir Path migrations) throws IOException, SQLException {
        extractMigrations("auth", migrations);
        String schema = "auth_upgrade";
        flyway(schema, migrations).target("2").load().migrate();

        try (var connection = connect(schema)) {
            // 固定 2dbaba17 的历史校验和，避免用改写过的旧迁移构造测试基线。
            assertThat(query(connection, "SELECT version || ':' || checksum FROM flyway_schema_history "
                    + "WHERE version IS NOT NULL ORDER BY installed_rank"))
                    .containsExactly("1:-1951794367", "2:1984014023");
            seedAuth(connection);
        }

        Flyway latest = flyway(schema, migrations).load();
        latest.migrate();
        latest.validate();

        try (var connection = connect(schema)) {
            assertThat(query(connection, """
                    SELECT client_id || ':' || enabled || ':' || authorization_grant_types
                    FROM oauth2_client ORDER BY client_id
                    """)).containsExactly("legacy-only:false:", "mixed:true:authorization_code,refresh_token,tenant_switch",
                    "unaffected:false:client_credentials");
            assertThat(query(connection, "SELECT username FROM auth_account WHERE id = 7001 AND NOT bootstrap_admin"))
                    .containsExactly("historical-user");
            assertThat(query(connection, """
                    SELECT registered_client_id || ':' || principal_name || ':' || authorization_grant_type
                           || ':' || access_token_value || ':' || refresh_token_value
                    FROM oauth2_authorization
                    WHERE id = 'historical-session' AND eagle_access_jti = 'historical-jti'
                      AND access_token_expires_at = timestamptz '2026-12-01 12:00:00Z'
                      AND refresh_token_expires_at = timestamptz '2026-12-02 12:00:00Z'
                    """)).containsExactly("7101:historical-user:authorization_code:fixture-access:fixture-refresh");
            assertThat(query(connection, """
                    SELECT version FROM flyway_schema_history WHERE success AND version NOT IN ('1', '2')
                    """)).contains("202612010000", "202612010001", "202612020000", "202612030001", "202612090001");
            assertThat(query(connection, "SELECT to_regclass('event_publication')::text"))
                    .containsExactly("event_publication");
            assertThat(query(connection, "SELECT to_regclass('outbox_record')::text"))
                    .containsExactly("outbox_record");
        }
        assertThat(latest.migrate().migrationsExecuted).isZero();
    }

    @Test
    @DisplayName("System 从历史版本 1 校验迁移并保留用户和角色关联")
    void shouldPreserveSystemV1UserRole(@TempDir Path migrations) throws IOException, SQLException {
        extractMigrations("system", migrations);
        String schema = "system_upgrade";
        flyway(schema, migrations).target("1").load().migrate();

        try (var connection = connect(schema); var statement = connection.createStatement()) {
            assertThat(query(connection, "SELECT checksum::text FROM flyway_schema_history WHERE version = '1'"))
                    .containsExactly("-875360970");
            statement.executeUpdate("""
                    INSERT INTO sys_user (id, account_id, create_time, version, username)
                    VALUES (7201, 7001, timestamp '2026-11-30 12:00:00', 0, 'historical-user')
                    """);
            statement.executeUpdate("""
                    INSERT INTO sys_role (id, sort_order, create_time, version, data_scope, role_type,
                                          status, role_code, role_name)
                    VALUES (7301, 0, timestamp '2026-11-30 12:00:00', 0, 'SELF', 'BUSINESS',
                            'NORMAL', 'historical-role', 'Historical role')
                    """);
            statement.executeUpdate("INSERT INTO sys_user_role (user_id, role_id) VALUES (7201, 7301)");
        }

        Flyway latest = flyway(schema, migrations).load();
        latest.migrate();
        latest.validate();
        try (var connection = connect(schema)) {
            assertThat(query(connection, """
                    SELECT u.account_id || ':' || u.username || ':' || r.role_code
                    FROM sys_user u JOIN sys_user_role ur ON ur.user_id = u.id
                    JOIN sys_role r ON r.id = ur.role_id
                    WHERE u.id = 7201
                    """)).containsExactly("7001:historical-user:historical-role");
        }
        assertThat(latest.migrate().migrationsExecuted).isZero();
    }

    @Test
    @DisplayName("字典升级修复悬空、跨字典和循环父引用，保留正常子树与全部节点")
    void shouldKeepAllNodesWhenRepairingHistoricalDictionaryTrees(@TempDir Path migrations) throws Exception {
        extractMigrations("system", migrations);
        String schema = "dict_tree_upgrade";
        flyway(schema, migrations).target("202612090001").load().migrate();
        try (var connection = connect(schema); var statement = connection.createStatement()) {
            statement.executeUpdate("""
                    INSERT INTO sys_dict(id, dict_type, dict_name, system_flag, status, create_time, version)
                    VALUES (10, 'USER_STATUS', '状态', false, 'ACTIVE', now(), 0),
                           (20, 'USER_GENDER', '性别', false, 'ACTIVE', now(), 0)
                    """);
            statement.executeUpdate("""
                    INSERT INTO sys_dict_item(id, dict_id, parent_id, dict_type, item_value, name, status, create_time, version)
                    SELECT id, dict_id, parent_id, CASE dict_id WHEN 10 THEN 'USER_STATUS' ELSE 'USER_GENDER' END,
                           'key' || id, 'item', 'ACTIVE', now(), 0
                    FROM (VALUES (1,10,0), (2,10,1), (3,10,50), (4,10,3), (5,10,8),
                                 (6,10,7), (7,10,6), (8,20,0), (9,20,9), (10,10,7)) AS n(id,dict_id,parent_id)
                    """);
        }
        Flyway latest = flyway(schema, migrations).load();
        latest.migrate();
        latest.validate();
        try (var connection = connect(schema)) {
            assertThat(query(connection, "SELECT id || ':' || parent_id FROM sys_dict_item ORDER BY id"))
                    .containsExactly("1:0", "2:1", "3:0", "4:3", "5:0", "6:0", "7:6", "8:0", "9:0", "10:7");
        }
        assertThat(latest.migrate().migrationsExecuted).isZero();
    }

    private static void seedAuth(Connection connection) throws SQLException {
        try (var statement = connection.createStatement()) {
            statement.executeUpdate("""
                    INSERT INTO auth_account (id, create_time, version, status, username, password)
                    VALUES (7001, timestamp '2026-11-30 12:00:00', 0, 'ACTIVE', 'historical-user', 'test-fixture')
                    """);
            statement.executeUpdate("""
                    INSERT INTO oauth2_client (id, client_id, client_name, enabled, authorization_grant_types,
                                               client_authentication_methods, scopes, access_token_ttl_seconds,
                                               refresh_token_ttl_seconds, create_time, version)
                    VALUES (7101, 'mixed', 'Mixed', true,
                            'authorization_code, taobao_app, refresh_token, phone_one_click, social_bind',
                            'none', 'openid', 600, 3600, timestamp '2026-11-30 12:00:00', 0),
                           (7102, 'legacy-only', 'Legacy only', true, 'taobao_app, social_bind',
                            'none', 'openid', 600, 3600, timestamp '2026-11-30 12:00:00', 0),
                           (7103, 'unaffected', 'Unaffected', false, 'client_credentials',
                            'client_secret_basic', 'openid', 600, 3600, timestamp '2026-11-30 12:00:00', 0)
                    """);
            statement.executeUpdate("""
                    INSERT INTO oauth2_authorization (id, registered_client_id, principal_name, authorization_grant_type,
                                                     access_token_value, access_token_expires_at, access_token_metadata,
                                                     refresh_token_value, refresh_token_expires_at)
                    VALUES ('historical-session', '7101', 'historical-user', 'authorization_code',
                            'fixture-access', timestamptz '2026-12-01 12:00:00Z', '{"claims":{"jti":"historical-jti"}}',
                            'fixture-refresh', timestamptz '2026-12-02 12:00:00Z')
                    """);
        }
    }

    private static void extractMigrations(String service, Path directory) throws IOException {
        var jarPath = System.getProperty("eagle.smoke." + service + "Jar");
        if (jarPath == null) {
            throw new IllegalStateException("缺少冒烟测试的 " + service + " bootJar");
        }
        try (var jar = new ZipFile(jarPath)) {
            for (var entries = jar.entries(); entries.hasMoreElements(); ) {
                var entry = entries.nextElement();
                String name = entry.getName();
                if (name.startsWith(MIGRATION_PREFIX) && name.endsWith(".sql")) {
                    try (var input = jar.getInputStream(entry)) {
                        Files.copy(input, directory.resolve(Path.of(name).getFileName()));
                    }
                }
            }
        }
    }

    private static FluentConfiguration flyway(String schema, Path directory) {
        return Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .defaultSchema(schema)
                .locations("filesystem:" + directory.toAbsolutePath());
    }

    private static Connection connect(String schema) throws SQLException {
        var connection = DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        try {
            connection.setSchema(schema);
            return connection;
        } catch (SQLException e) {
            connection.close();
            throw e;
        }
    }

    private static List<String> query(Connection connection, String sql) throws SQLException {
        List<String> results = new ArrayList<>();
        try (var statement = connection.createStatement(); var rows = statement.executeQuery(sql)) {
            while (rows.next()) {
                results.add(rows.getString(1));
            }
        }
        return results;
    }
}
