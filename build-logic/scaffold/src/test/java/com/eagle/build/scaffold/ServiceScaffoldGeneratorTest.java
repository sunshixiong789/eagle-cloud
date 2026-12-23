package com.eagle.build.scaffold;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DisplayName("ServiceScaffoldGenerator")
class ServiceScaffoldGeneratorTest {

    @Test
    @DisplayName("in-repo 模式生成四层结构、约定插件与 Flyway 脚本且不生成 settings.gradle")
    void generatesInRepoService(@TempDir Path tempDir) throws IOException {
        Path repoRoot = createFakeRepoRoot(tempDir.resolve("repo"));
        Path targetDir = tempDir.resolve("out/eagle-order-service");

        ScaffoldSpec spec = new ScaffoldSpec(
                "order",
                ScaffoldMode.IN_REPO,
                "com.eagle",
                "com.eagle.order",
                "core",
                8083,
                18083,
                50000,
                ScaffoldFeature.parseCsv("jpa,redis,amqp"),
                "2.0.0-SNAPSHOT",
                Map.of(),
                targetDir,
                false);

        ServiceScaffoldGenerator.GenerateResult result = new ServiceScaffoldGenerator(repoRoot).generate(spec);

        assertFalse(Files.exists(targetDir.resolve("settings.gradle")));
        assertFalse(Files.exists(targetDir.resolve("Dockerfile")));
        assertTrue(Files.exists(targetDir.resolve("build.gradle")));
        String buildGradle = Files.readString(targetDir.resolve("build.gradle"));
        assertTrue(buildGradle.contains("id 'eagle.service-conventions'"));
        assertTrue(buildGradle.contains("project(':eagle-starter:eagle-data-jpa-starter')"));
        assertTrue(buildGradle.contains("project(':eagle-starter:eagle-redis-starter')"));
        assertTrue(buildGradle.contains("project(':eagle-starter:eagle-amqp-starter')"));
        String appYml = Files.readString(targetDir.resolve("src/main/resources/application.yml"));
        assertFalse(appYml.contains("extra-allowed-type-prefixes:"));
        assertTrue(appYml.contains("EAGLE_TENANT_ENABLED:false"));

        assertTrue(appYml.contains("basename: messages,i18n/order-messages"));
        assertTrue(appYml.contains("classpath:db/migration/order"));
        assertTrue(Files.exists(targetDir.resolve("src/main/resources/i18n/order-messages_zh_CN.properties")));
        assertTrue(Files.exists(targetDir.resolve("src/main/resources/i18n/order-messages_en.properties")));
        assertTrue(Files.exists(targetDir.resolve("src/main/java/com/eagle/order/EagleOrderApplication.java")));
        assertTrue(Files.exists(targetDir.resolve("src/main/java/com/eagle/order/core/package-info.java")));
        assertTrue(Files.exists(targetDir.resolve("src/main/java/com/eagle/order/core/domain/model/enums/OrderErrorCode.java")));
        assertTrue(Files.exists(targetDir.resolve("src/main/java/com/eagle/order/core/interfaces/dto/OrderStatusResponse.java")));
        String prod = Files.readString(targetDir.resolve("src/main/resources/application-prod.yml"));
        assertTrue(prod.contains("instance-id: ${spring.application.name}-${spring.cloud.consul.discovery.ip-address}-${server.port}"));
        assertFalse(prod.contains("random.value"));
        assertTrue(prod.contains("include: readinessState,db,redis"));
        assertTrue(Files.exists(targetDir.resolve("src/main/resources/db/migration/order/V1__init.sql")));
        assertTrue(Files.exists(targetDir.resolve("src/test/java/com/eagle/order/LayeredArchitectureTest.java")));
        assertTrue(Files.exists(targetDir.resolve("src/test/java/com/eagle/order/ModulithArchitectureTest.java")));
        assertTrue(Files.exists(targetDir.resolve("src/test/java/com/eagle/order/ProfileConfigurationTest.java")));
        assertFalse(Files.exists(targetDir.resolve("AGENTS.md")));
        assertFalse(Files.exists(targetDir.resolve(".agents/skills/eagle-cloud/SKILL.md")));
        assertTrue(result.integrationChecklist().contains("include 'eagle-services:eagle-order-service'"));
        assertTrue(result.integrationChecklist().contains("CREATE DATABASE eagle_order;"));
    }

    @Test
    @DisplayName("standalone 模式生成独立工程、com.eagle.service 一行插件与 Dockerfile（无需复制 checkstyle.xml）")
    void generatesStandaloneService(@TempDir Path tempDir) throws IOException {
        Path repoRoot = createFakeRepoRoot(tempDir.resolve("repo"));
        Path targetDir = tempDir.resolve("ease-payment-service");

        ScaffoldSpec spec = new ScaffoldSpec(
                "payment",
                ScaffoldMode.STANDALONE,
                "com.easemind",
                "com.easemind.payment",
                "core",
                8084,
                18084,
                60000,
                ScaffoldFeature.parseCsv("audit-log,idempotency,outbox"),
                "2.0.0-SNAPSHOT",
                Map.of("springBoot", "4.2.0", "nullAway", "0.14.4"),
                targetDir,
                false);

        new ServiceScaffoldGenerator(repoRoot).generate(spec);

        assertTrue(Files.exists(targetDir.resolve("settings.gradle")));
        assertTrue(Files.exists(targetDir.resolve("Dockerfile")));
        assertFalse(Files.exists(targetDir.resolve("config/checkstyle/checkstyle.xml")));
        String buildGradle = Files.readString(targetDir.resolve("build.gradle"));
        assertTrue(buildGradle.contains("id 'com.eagle.service' version '2.0.0-SNAPSHOT'"));
        assertTrue(buildGradle.contains("com.eagle:eagle-audit-log-starter"));
        assertTrue(buildGradle.contains("com.eagle:eagle-idempotency-starter"));
        assertTrue(buildGradle.contains("com.eagle:eagle-redis-starter"));

        String settingsGradle = Files.readString(targetDir.resolve("settings.gradle"));
        assertTrue(settingsGradle.contains("mavenLocal()"));

        String appClass = Files.readString(
                targetDir.resolve("src/main/java/com/easemind/payment/EaglePaymentApplication.java"));
        assertTrue(appClass.contains("@EnableEagleAuditLogController"));
        assertTrue(appClass.contains("@EnableCaching"));

        assertTrue(Files.exists(targetDir.resolve("AGENTS.md")));
        assertTrue(Files.exists(targetDir.resolve(".agents/skills/eagle-cloud/SKILL.md")));
        assertTrue(Files.exists(targetDir.resolve(".agents/skills/eagle-cloud/references/common.md")));
        String agentsMd = Files.readString(targetDir.resolve("AGENTS.md"));
        assertTrue(agentsMd.contains("com.easemind.payment"));
        assertTrue(agentsMd.contains(".agents/skills/eagle-cloud/SKILL.md"));
        assertTrue(agentsMd.contains("./gradlew checkstyleMain test"));
        assertTrue(agentsMd.contains("git commit"));
        String appYml = Files.readString(targetDir.resolve("src/main/resources/application.yml"));
        assertTrue(appYml.contains("extra-allowed-type-prefixes:"));
        assertTrue(appYml.contains("- com.easemind.payment."));
        assertTrue(appYml.contains("      - classpath:db/migration/payment\n      - classpath:db/audit/postgresql\n      - classpath:db/outbox/postgresql"));
    }

    @Test
    @DisplayName("jpa 搭配 audit-log / outbox 时自动在 application.yml 挂载内置 Flyway DDL 路径")
    void appendsStarterFlywayLocationsWhenJpaCombinedWithAuditOrOutbox(@TempDir Path tempDir) throws IOException {
        Path repoRoot = createFakeRepoRoot(tempDir.resolve("repo"));
        Path targetDir = tempDir.resolve("ease-ledger-service");

        ScaffoldSpec spec = new ScaffoldSpec(
                "ledger",
                ScaffoldMode.STANDALONE,
                "com.easemind",
                "com.easemind.ledger",
                "core",
                8085,
                18085,
                62000,
                ScaffoldFeature.parseCsv("jpa,audit-log,outbox"),
                "2.0.0-SNAPSHOT",
                Map.of("springBoot", "4.2.0", "nullAway", "0.14.4"),
                targetDir,
                false);

        new ServiceScaffoldGenerator(repoRoot).generate(spec);

        String appYml = Files.readString(targetDir.resolve("src/main/resources/application.yml"));
        assertTrue(appYml.contains("classpath:db/migration/ledger"));
        assertTrue(appYml.contains("classpath:db/audit/postgresql"));
        assertTrue(appYml.contains("classpath:db/outbox/postgresql"));
    }

    @Test
    @DisplayName("特性解析自动展开传递依赖（idempotency -> redis，outbox -> jpa）")
    void expandsTransitiveFeatures() {
        Set<ScaffoldFeature> expanded = ScaffoldFeature.parseCsv("idempotency,outbox");
        assertTrue(expanded.contains(ScaffoldFeature.IDEMPOTENCY));
        assertTrue(expanded.contains(ScaffoldFeature.REDIS));
        assertTrue(expanded.contains(ScaffoldFeature.OUTBOX));
        assertTrue(expanded.contains(ScaffoldFeature.JPA));
    }

    @Test
    @DisplayName("参数校验拒绝非法名称、保留名、裸 com.eagle 包、撞号段及非空目录覆盖")
    void validatesInputsAndRefusesNonEmptyOverwrite(@TempDir Path tempDir) throws IOException {
        Path repoRoot = createFakeRepoRoot(tempDir.resolve("repo"));
        Path nonEmpty = tempDir.resolve("existing");
        Files.createDirectories(nonEmpty);
        Files.writeString(nonEmpty.resolve("keep.txt"), "keep");

        assertThrows(IllegalArgumentException.class, () -> new ScaffoldSpec(
                "auth", ScaffoldMode.IN_REPO, "com.eagle", "com.eagle.auth2", "core",
                8083, 18083, 50000, Set.of(), "2.0.0", Map.of(), nonEmpty, false));
        assertThrows(IllegalArgumentException.class, () -> new ScaffoldSpec(
                "order", ScaffoldMode.IN_REPO, "com.eagle", "com.eagle", "core",
                8083, 18083, 50000, Set.of(), "2.0.0", Map.of(), nonEmpty, false));
        assertThrows(IllegalArgumentException.class, () -> new ScaffoldSpec(
                "order", ScaffoldMode.IN_REPO, "com.eagle", "com.eagle.order", "core",
                8083, 8083, 50000, Set.of(), "2.0.0", Map.of(), nonEmpty, false));
        assertThrows(IllegalArgumentException.class, () -> new ScaffoldSpec(
                "order", ScaffoldMode.IN_REPO, "com.eagle", "com.eagle.order", "core",
                8083, 18083, 49999, Set.of(), "2.0.0", Map.of(), nonEmpty, false));

        ScaffoldSpec spec = new ScaffoldSpec(
                "order", ScaffoldMode.IN_REPO, "com.eagle", "com.eagle.order", "core",
                8083, 18083, 50000, Set.of(), "2.0.0", Map.of(), nonEmpty, false);
        assertThrows(IllegalStateException.class, () -> new ServiceScaffoldGenerator(repoRoot).generate(spec));
        assertEquals("EagleOrderApplication", spec.applicationClassName());
    }

    @Test
    @DisplayName("就绪组只在显式或间接依赖 JPA 时检查数据库，生成测试同步验证")
    void shouldIncludeDatabaseOnlyWhenJpaIsRequired(@TempDir Path tempDir) throws IOException {
        Path repo = createFakeRepoRoot(tempDir.resolve("repo"));
        for (String feature : new String[]{"", "jpa", "outbox"}) {
            Path target = tempDir.resolve("sample-" + feature);
            var spec = new ScaffoldSpec("order", ScaffoldMode.IN_REPO, "com.eagle", "com.eagle.order", "core",
                    8083, 18083, 50000, ScaffoldFeature.parseCsv(feature), "2.0.0-SNAPSHOT", Map.of(), target, false);
            new ServiceScaffoldGenerator(repo).generate(spec);
            String expected = feature.isEmpty() ? "readinessState,redis" : "readinessState,db,redis";
            String prod = Files.readString(target.resolve("src/main/resources/application-prod.yml"));
            assertTrue(prod.lines().map(String::strip).anyMatch(("include: " + expected)::equals));
            String test = Files.readString(target.resolve("src/test/java/com/eagle/order/ProfileConfigurationTest.java"));
            assertTrue(test.contains(".isEqualTo(\"" + expected + "\");"));
        }
    }

    private static Path createFakeRepoRoot(Path root) throws IOException {
        Files.createDirectories(root.resolve("config/checkstyle"));
        Files.writeString(root.resolve("config/checkstyle/checkstyle.xml"), "<module name=\"Checker\"/>");
        Files.createDirectories(root.resolve("eagle-services"));
        Files.writeString(root.resolve("eagle-services/Dockerfile"), "FROM eclipse-temurin:25-jre-alpine\n");
        Files.createDirectories(root.resolve(".agents/skills/eagle-cloud/references"));
        Files.writeString(root.resolve(".agents/skills/eagle-cloud/SKILL.md"), "# Eagle Cloud\n");
        Files.writeString(root.resolve(".agents/skills/eagle-cloud/references/common.md"), "# Common\n");
        return root;
    }
}
