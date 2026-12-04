package com.eagle.build;

import org.gradle.api.Project;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Properties;

/**
 * 约定插件运行时辅助工具。
 *
 * <p>使 {@code eagle.java-conventions} 与 {@code eagle.service-conventions} 既能在
 * {@code eagle-cloud} 主仓库内直接引用 {@code :eagle-bom} 与 {@code config/checkstyle/checkstyle.xml}，
 * 也能在发布到 Maven/Nexus 后脱离主仓库独立运行。
 */
public final class EagleConventionsSupport {

    public static final BigDecimal DEFAULT_EXTERNAL_INSTRUCTION_COVERAGE = new BigDecimal("0.50");
    public static final BigDecimal DEFAULT_DOMAIN_BRANCH_COVERAGE = new BigDecimal("0.60");

    private static final String BUILD_PROPS_RESOURCE = "/com/eagle/build/eagle-build.properties";
    private static final String CHECKSTYLE_RESOURCE = "/com/eagle/build/checkstyle/checkstyle.xml";
    private static final Properties BUILD_PROPS = loadBuildProperties();
    private static final Map<String, BigDecimal> RECORDED_INSTRUCTION_BASELINES = Map.ofEntries(
            Map.entry("eagle-auth-service", new BigDecimal("0.65")),
            Map.entry("eagle-gateway-service", new BigDecimal("0.70")),
            Map.entry("eagle-system-service", new BigDecimal("0.53")),
            Map.entry("eagle-amqp-starter", new BigDecimal("0.58")),
            Map.entry("eagle-audit-log-starter", new BigDecimal("0.17")),
            Map.entry("eagle-common-starter", new BigDecimal("0.35")),
            Map.entry("eagle-data-jpa-starter", new BigDecimal("0.70")),
            Map.entry("eagle-encrypt-starter", new BigDecimal("0.75")),
            Map.entry("eagle-id-generator-starter", new BigDecimal("0.48")),
            Map.entry("eagle-idempotency-starter", new BigDecimal("0.69")),
            Map.entry("eagle-openapi-starter", new BigDecimal("0.74")),
            Map.entry("eagle-outbox-starter", new BigDecimal("0.85")),
            Map.entry("eagle-redis-starter", new BigDecimal("0.21")),
            Map.entry("eagle-resilience-starter", new BigDecimal("0.28")),
            Map.entry("eagle-resource-server-starter", new BigDecimal("0.48")),
            Map.entry("eagle-restclient-starter", new BigDecimal("0.92")),
            Map.entry("eagle-scheduler-starter", new BigDecimal("0.95")),
            Map.entry("eagle-tracing-starter", new BigDecimal("0.95"))
    );

    private EagleConventionsSupport() {
    }

    /**
     * 读取模块默认的指令覆盖率基线；未登记在台账中的外部服务采用默认下限 {@code 0.50}。
     */
    public static BigDecimal defaultInstructionCoverage(String projectName) {
        return RECORDED_INSTRUCTION_BASELINES.getOrDefault(projectName, DEFAULT_EXTERNAL_INSTRUCTION_COVERAGE);
    }

    /**
     * 读取随插件打包的构件版本号。
     */
    public static String eagleVersion() {
        return version("eagle");
    }

    /**
     * 读取随插件打包的工具版本号。
     */
    public static String version(String key) {
        String value = BUILD_PROPS.getProperty(key);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("Missing version key '" + key + "' in " + BUILD_PROPS_RESOURCE);
        }
        return value;
    }

    /**
     * 解析 BOM 依赖坐标：主仓库内优先使用项目依赖 {@code :eagle-bom}，外部仓库使用发布的 Maven 坐标。
     */
    public static Object resolveBomDependency(Project project) {
        if (project.findProject(":eagle-bom") != null) {
            return project.getDependencies().project(java.util.Map.of("path", ":eagle-bom"));
        }
        return "com.eagle:eagle-bom:" + eagleVersion();
    }

    /**
     * 读取打包在插件 JAR 内的 Checkstyle 规则文本。
     */
    public static String checkstyleXml() {
        try (InputStream in = EagleConventionsSupport.class.getResourceAsStream(CHECKSTYLE_RESOURCE)) {
            if (in == null) {
                throw new IllegalStateException("Missing bundled checkstyle config: " + CHECKSTYLE_RESOURCE);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("Failed to read bundled checkstyle config", e);
        }
    }

    private static Properties loadBuildProperties() {
        Properties props = new Properties();
        try (InputStream in = EagleConventionsSupport.class.getResourceAsStream(BUILD_PROPS_RESOURCE)) {
            if (in == null) {
                throw new IllegalStateException("Missing bundled build properties: " + BUILD_PROPS_RESOURCE);
            }
            props.load(in);
            return props;
        } catch (IOException e) {
            throw new IllegalStateException("Failed to load bundled build properties", e);
        }
    }
}
