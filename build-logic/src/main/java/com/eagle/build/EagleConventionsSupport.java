package com.eagle.build;

import org.gradle.api.Project;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Properties;

/**
 * 约定插件运行时辅助工具。
 *
 * <p>使 {@code eagle.java-conventions} 与 {@code eagle.service-conventions} 既能在
 * {@code eagle-cloud} 主仓库内直接引用 {@code :eagle-bom} 与 {@code config/checkstyle/checkstyle.xml}，
 * 也能在发布到 Maven/Nexus 后脱离主仓库独立运行。
 */
public final class EagleConventionsSupport {

    private static final String BUILD_PROPS_RESOURCE = "/com/eagle/build/eagle-build.properties";
    private static final String CHECKSTYLE_RESOURCE = "/com/eagle/build/checkstyle/checkstyle.xml";
    private static final Properties BUILD_PROPS = loadBuildProperties();

    private EagleConventionsSupport() {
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
