package com.eagle.build.template;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DisplayName("ProjectTemplateExporter")
class ProjectTemplateExporterTest {

    private static final TemplateIdentity SRC = new TemplateIdentity(
            "phoenix", "com.phoenix", "phoenix-cloud", "Phoenix Cloud", "phoenix.com", "phoenix.cloud");

    private static final TemplateIdentity DST = new TemplateIdentity(
            "aurora", "io.acme.aurora", "aurora-pay-cloud", "Aurora Pay Cloud", "aurora.io", "aurora.io");

    @Test
    @DisplayName("独立后端模板保留 Java 同名包和后端规范，隔离前端与跨端入口")
    void shouldKeepOnlyBackendWhenExportingMonorepo(@TempDir Path tempDir) throws IOException {
        Path repo = tempDir.resolve("source");
        Path out = tempDir.resolve("output");
        write(repo, "web/package.json", "{}");
        write(repo, "src/main/java/web/Controller.java", "class Controller {}");
        write(repo, "Makefile", "dev:");
        write(repo, ".github/workflows/web-ci.yml", "name: Web");
        write(repo, ".github/workflows/pr-ci.yml", "name: Pull Request CI");
        write(repo, ".github/workflows/ci.yml", """
                on:
                  push:
                    branches: [master]
                    paths-ignore:
                      - '.idea/**'
                      - 'web/**'
                  workflow_call:
                jobs:
                  security:
                    steps:
                      - with:
                          scan-ref: '.'
                          skip-dirs: 'web'
                """);
        write(repo, ".gitignore", "/.turbo/\n.gradle\n");
        write(repo, ".ignore", "web/pnpm-lock.yaml\n");
        write(repo, ".agents/skills/eagle-web-module/SKILL.md", "# web");
        write(repo, "README.md", "| a | b |\n|---|---|\n| 1 | 2 |\n| web | 3 <!-- fullstack-line --> |\n");
        write(repo, "AGENTS.md", "before<!-- fullstack:start -->Web\n<!-- fullstack:end -->after");

        new ProjectTemplateExporter(repo).export(new ProjectTemplateSpec(SRC, DST, out, false, false));

        assertFalse(Files.exists(out.resolve("web")));
        assertFalse(Files.exists(out.resolve("Makefile")));
        assertFalse(Files.exists(out.resolve(".ignore")));
        assertFalse(Files.exists(out.resolve(".github/workflows/web-ci.yml")));
        assertFalse(Files.exists(out.resolve(".github/workflows/pr-ci.yml")));
        assertFalse(Files.exists(out.resolve(".agents/skills/eagle-web-module/SKILL.md")));
        assertTrue(Files.exists(out.resolve(".github/workflows/ci.yml")));
        assertTrue(Files.exists(out.resolve("src/main/java/web/Controller.java")));
        assertEquals("beforeafter", Files.readString(out.resolve("AGENTS.md")));
        assertEquals("| a | b |\n|---|---|\n| 1 | 2 |\n", Files.readString(out.resolve("README.md")));
        assertEquals(".gradle\n", Files.readString(out.resolve(".gitignore")));
        String exportedCi = Files.readString(out.resolve(".github/workflows/ci.yml"));
        assertFalse(exportedCi.contains("web/**"));
        assertFalse(exportedCi.contains("skip-dirs: 'web'"));
        assertTrue(exportedCi.contains("- '.idea/**'"));
        assertTrue(exportedCi.contains("  pull_request:\n"));
        assertFalse(exportedCi.contains("  workflow_call:"));
        assertFalse(exportedCi.contains("  pull_request:\n    paths-ignore:"));
    }

    @Test
    @DisplayName("完整重写多级包名、插件文件、Checkstyle、正则、SQL、Banner 并保留二进制与可执行权限")
    void exportsRepositoryWithMultiSegmentPackageAndZeroResiduals(@TempDir Path tempDir) throws IOException {
        Path repo = tempDir.resolve("src-repo");
        Path target = tempDir.resolve("out-repo");
        byte[] binaryJar = new byte[]{0x50, 0x4B, 0x03, 0x04, 0x00, 0x11, 0x22, 0x7F};

        write(repo, "settings.gradle", """
                rootProject.name = 'phoenix-cloud'
                include 'phoenix-bom'
                include 'phoenix-services:phoenix-auth-service'
                """);
        write(repo, "build-logic/src/main/groovy/com.phoenix.service.gradle", """
                plugins {
                    id 'phoenix.service-conventions'
                }
                """);
        write(repo, "build-logic/src/main/java/com/phoenix/build/PhoenixSupport.java", """
                package com.phoenix.build;
                public class PhoenixSupport {
                    private static final String PROPS = "/com/phoenix/build/phoenix-build.properties";
                    private static final String REGEX = "^import\\\\s+com\\\\.phoenix\\\\.system\\\\..*;";
                }
                """);
        write(repo, "config/checkstyle/checkstyle.xml", """
                <module name="SuppressionXpathSingleFilter">
                    <property name="files" value="[\\\\/]com[\\\\/]phoenix[\\\\/]audit[\\\\/]AuditLogRecord[.]java$"/>
                </module>
                """);
        write(repo, "phoenix-starter/phoenix-common-starter/src/main/java/com/phoenix/common/PhoenixUser.java", """
                package com.phoenix.common;
                public record PhoenixUser(String id) {}
                """);
        write(repo, "phoenix-starter/phoenix-common-starter/src/main/resources/META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports",
                "com.phoenix.common.PhoenixAutoConfiguration\n");
        write(repo, "phoenix-services/phoenix-auth-service/src/main/resources/application.yml", """
                phoenix:
                  jwt:
                    issuer: https://auth.phoenix.com
                  gray-tag: ${PHOENIX_GRAY_TAG:stable}
                """);
        write(repo, "phoenix-services/phoenix-auth-service/src/main/resources/banner.txt", """
                ██████╗ ██╗  ██╗
                ::  Phoenix Enterprise Platform  ::
                """);
        write(repo, "phoenix-starter/phoenix-audit-log-starter/src/main/resources/db/audit/postgresql/V1__create_phoenix_audit_log.sql",
                "CREATE TABLE phoenix_audit_log (id BIGINT PRIMARY KEY);\n");
        write(repo, "deploy/helm/phoenix-service/templates/deployment.yaml", """
                metadata:
                  annotations:
                    phoenix.cloud/gray: {{ .Values.grayTag | quote }}
                """);
        write(repo, ".agents/skills/phoenix-cloud/SKILL.md", "# Phoenix Cloud Skill\n");
        write(repo, ".idea/dictionaries/phoenix.xml", "<component name=\"ProjectDictionaryState\"/>\n");
        write(repo, "gradlew", "#!/bin/sh\necho phoenix-cloud\n");
        repo.resolve("gradlew").toFile().setExecutable(true, false);

        Path jarPath = repo.resolve("gradle/wrapper/gradle-wrapper.jar");
        Files.createDirectories(jarPath.getParent());
        Files.write(jarPath, binaryJar);

        // 这些本地产物在降级遍历模式下必须被跳过
        write(repo, "gradle.properties", "nexusPassword=secret-phoenix\n");
        write(repo, ".env", "PHOENIX_SECRET=123\n");
        write(repo, "build/tmp/stale.txt", "phoenix");
        write(repo, ".idea/workspace.xml", "<project>phoenix</project>");

        ProjectTemplateSpec spec = new ProjectTemplateSpec(SRC, DST, target, false, false);
        ProjectTemplateExporter.ExportResult result = new ProjectTemplateExporter(repo).export(spec);

        assertEquals(target.toAbsolutePath().normalize(), result.targetDir());
        assertEquals(1, result.binaryFileCount());
        assertEquals(1, result.rewrittenBannerCount());
        assertFalse(result.gitInitialized());

        // 校验本地脏文件被隔离
        assertFalse(Files.exists(target.resolve("gradle.properties")));
        assertFalse(Files.exists(target.resolve(".env")));
        assertFalse(Files.exists(target.resolve("build/tmp/stale.txt")));
        assertFalse(Files.exists(target.resolve(".idea/workspace.xml")));

        // 校验路径重写
        assertTrue(Files.exists(target.resolve("build-logic/src/main/groovy/io.acme.aurora.service.gradle")));
        assertTrue(Files.exists(target.resolve("build-logic/src/main/java/io/acme/aurora/build/AuroraSupport.java")));
        assertTrue(Files.exists(target.resolve(
                "aurora-starter/aurora-common-starter/src/main/java/io/acme/aurora/common/AuroraUser.java")));
        assertTrue(Files.exists(target.resolve(
                "aurora-starter/aurora-audit-log-starter/src/main/resources/db/audit/postgresql/V1__create_aurora_audit_log.sql")));
        assertTrue(Files.exists(target.resolve(".agents/skills/aurora-pay-cloud/SKILL.md")));
        assertTrue(Files.exists(target.resolve(".idea/dictionaries/aurora.xml")));

        // 校验内容重写
        String supportJava = Files.readString(target.resolve("build-logic/src/main/java/io/acme/aurora/build/AuroraSupport.java"));
        assertTrue(supportJava.contains("package io.acme.aurora.build;"));
        assertTrue(supportJava.contains("\"/io/acme/aurora/build/aurora-build.properties\""));
        assertTrue(supportJava.contains("io\\\\.acme\\\\.aurora\\\\.system\\\\..*;"));

        String checkstyle = Files.readString(target.resolve("config/checkstyle/checkstyle.xml"));
        assertTrue(checkstyle.contains("[\\\\/]io[\\\\/]acme[\\\\/]aurora[\\\\/]audit[\\\\/]AuditLogRecord[.]java$"));

        String appYml = Files.readString(target.resolve("aurora-services/aurora-auth-service/src/main/resources/application.yml"));
        assertTrue(appYml.contains("aurora:"));
        assertTrue(appYml.contains("https://auth.aurora.io"));
        assertTrue(appYml.contains("${AURORA_GRAY_TAG:stable}"));

        String deployYml = Files.readString(target.resolve("deploy/helm/aurora-service/templates/deployment.yaml"));
        assertTrue(deployYml.contains("aurora.io/gray:"));

        String banner = Files.readString(target.resolve("aurora-services/aurora-auth-service/src/main/resources/banner.txt"));
        assertTrue(banner.contains("AURORA  ::  Aurora Pay Cloud"));
        assertFalse(banner.contains("██████"));

        // 校验二进制与可执行权限
        assertArrayEquals(binaryJar, Files.readAllBytes(target.resolve("gradle/wrapper/gradle-wrapper.jar")));
        assertTrue(Files.isExecutable(target.resolve("gradlew")));
    }

    @Test
    @DisplayName("校验目标目录安全边界、非空覆盖保护与嵌套路径冲突")
    void validatesTargetDirectorySafetyAndOverwrite(@TempDir Path tempDir) throws IOException {
        Path repo = tempDir.resolve("repo");
        write(repo, "README.md", "# Phoenix Cloud\n");

        ProjectTemplateExporter exporter = new ProjectTemplateExporter(repo);

        // 拒绝导出到仓库根目录自身或父目录
        assertThrows(IllegalArgumentException.class,
                () -> exporter.export(new ProjectTemplateSpec(SRC, DST, repo, true, false)));
        assertThrows(IllegalArgumentException.class,
                () -> exporter.export(new ProjectTemplateSpec(SRC, DST, tempDir, true, false)));
        // 拒绝导出到仓库内部非 build/ 子目录
        assertThrows(IllegalArgumentException.class,
                () -> exporter.export(new ProjectTemplateSpec(SRC, DST, repo.resolve("subdir"), true, false)));

        // 允许导出到 repo/build/ 下用于自验证
        Path buildOut = repo.resolve("build/verify-out");
        exporter.export(new ProjectTemplateSpec(SRC, DST, buildOut, false, false));
        assertTrue(Files.exists(buildOut.resolve("README.md")));

        // 非空目录默认拒绝覆盖，传 force=true 时允许清空覆盖
        assertThrows(IllegalStateException.class,
                () -> exporter.export(new ProjectTemplateSpec(SRC, DST, buildOut, false, false)));
        write(buildOut, "stale-extra.txt", "should be deleted");
        exporter.export(new ProjectTemplateSpec(SRC, DST, buildOut, true, false));
        assertFalse(Files.exists(buildOut.resolve("stale-extra.txt")));
    }

    private static void write(Path root, String relativePath, String content) throws IOException {
        Path path = root.resolve(relativePath);
        if (path.getParent() != null) {
            Files.createDirectories(path.getParent());
        }
        Files.writeString(path, content, StandardCharsets.UTF_8);
    }
}
