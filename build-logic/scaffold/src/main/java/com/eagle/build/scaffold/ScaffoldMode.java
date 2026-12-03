package com.eagle.build.scaffold;

import java.util.Locale;

/**
 * 微服务脚手架生成模式。
 */
public enum ScaffoldMode {

    /** 生成到当前 eagle-cloud 仓库的 {@code eagle-services/} 目录下，复用仓库内 {@code build-logic} 与工程项目依赖。 */
    IN_REPO("in-repo"),

    /** 生成独立业务微服务仓库（含 {@code settings.gradle}、BOM/Starter 坐标、Checkstyle、Dockerfile 与 Wrapper）。 */
    STANDALONE("standalone");

    private final String cliValue;

    ScaffoldMode(String cliValue) {
        this.cliValue = cliValue;
    }

    public String cliValue() {
        return cliValue;
    }

    /**
     * 解析模式字符串（支持 {@code in-repo} / {@code in_repo} 与 {@code standalone}）。
     *
     * @param raw 输入字符串，可为 null 或空白（默认 {@link #IN_REPO}）
     * @return 解析后的 {@link ScaffoldMode}
     */
    public static ScaffoldMode fromString(String raw) {
        if (raw == null || raw.isBlank()) {
            return IN_REPO;
        }
        String normalized = raw.trim().toLowerCase(Locale.ROOT).replace('_', '-');
        return switch (normalized) {
            case "in-repo" -> IN_REPO;
            case "standalone" -> STANDALONE;
            default -> throw new IllegalArgumentException(
                    "不支持的生成模式: '" + raw + "'，仅支持 in-repo 或 standalone");
        };
    }
}
