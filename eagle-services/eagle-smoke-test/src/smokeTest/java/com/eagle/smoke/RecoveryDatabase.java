package com.eagle.smoke;

import org.testcontainers.postgresql.PostgreSQLContainer;

import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;

/** 只供已停写的一次性冒烟环境使用。所有库完成校验后才允许改名，失败时保持应用停机。 */
final class RecoveryDatabase {
    private static final Pattern ROW = Pattern.compile("([a-z_][a-z0-9_]*)\\|([0-9]+)\\|([a-f0-9]{64})");

    private RecoveryDatabase() {}

    static void restore(PostgreSQLContainer pg, List<String> scopes) throws Exception {
        String sql = Files.readString(TenantSmokeEnvironment.requiredPath("eagle.smoke.inventorySql"));
        for (String scope : scopes) {
            String db = "eagle_" + scope;
            var before = inventory(pg, db, scope, sql);
            String snapshot = "/tmp/" + db + ".dump";
            exec(pg, "pg_dump", "-U", "eagle", "-Fc", "-f", snapshot, db);
            exec(pg, "createdb", "-U", "eagle", db + "_restored");
            exec(pg, "pg_restore", "--exit-on-error", "-U", "eagle", "-d", db + "_restored", snapshot);
            var after = inventory(pg, db + "_restored", scope, sql);
            requireMatch(scope, before, after);
        }
        for (String scope : scopes) {
            String db = "eagle_" + scope;
            exec(pg, "psql", "-X", "-v", "ON_ERROR_STOP=1", "-U", "eagle", "-d", "postgres",
                    "-c", "ALTER DATABASE " + db + " RENAME TO " + db + "_original",
                    "-c", "ALTER DATABASE " + db + "_restored RENAME TO " + db);
        }
    }

    private static Map<String, String> inventory(PostgreSQLContainer pg, String db, String scope, String sql)
            throws Exception {
        String out = exec(pg, "psql", "-XqAt", "-v", "ON_ERROR_STOP=1", "-U", "eagle", "-d", db,
                "-c", "SET eagle.recovery_scope='" + scope + "';\n" + sql);
        return parse(out);
    }

    static Map<String, String> parse(String out) {
        var tables = new TreeMap<String, String>();
        for (String line : out.lines().toList()) {
            var match = ROW.matcher(line);
            if (!match.matches() || tables.put(match.group(1), match.group(2) + ":" + match.group(3)) != null) {
                throw new IllegalStateException("恢复清单格式异常或表名重复");
            }
        }
        if (tables.isEmpty()) {
            throw new IllegalStateException("恢复清单为空");
        }
        return tables;
    }

    static void requireMatch(String scope, Map<String, String> before, Map<String, String> after) {
        var tables = new TreeSet<>(before.keySet());
        tables.addAll(after.keySet());
        for (var table : tables) {
            System.out.printf("V01_TABLE %s %s %s %s%n", scope, table,
                    before.getOrDefault(table, "missing"), after.getOrDefault(table, "missing"));
        }
        if (!before.equals(after)) {
            throw new IllegalStateException("恢复逐表对账失败，停止切流 " + scope);
        }
    }

    private static String exec(PostgreSQLContainer pg, String... command) throws Exception {
        var result = pg.execInContainer(command);
        if (result.getExitCode() != 0) {
            throw new IllegalStateException("恢复失败，停止切流 " + command[0] + " " + result.getStderr());
        }
        return result.getStdout();
    }
}
