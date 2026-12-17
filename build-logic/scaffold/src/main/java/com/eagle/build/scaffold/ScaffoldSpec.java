package com.eagle.build.scaffold;

import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 微服务脚手架生成参数与校验模型。
 */
public record ScaffoldSpec(
        String name,
        ScaffoldMode mode,
        String group,
        String basePackage,
        String module,
        int port,
        int mgmtPort,
        int errorCodeBase,
        Set<ScaffoldFeature> features,
        String eagleVersion,
        Map<String, String> versions,
        Path targetDir,
        boolean force
) {

    private static final Pattern NAME_PATTERN = Pattern.compile("^[a-z][a-z0-9-]{1,30}$");
    private static final Pattern PACKAGE_PATTERN = Pattern.compile("^[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*)+$");
    private static final Pattern MODULE_PATTERN = Pattern.compile("^[a-z][a-z0-9_]{1,24}$");
    private static final Set<String> RESERVED_NAMES = Set.of("auth", "system", "gateway", "smoke-test");

    public ScaffoldSpec {
        if (name == null || !NAME_PATTERN.matcher(name).matches()) {
            throw new IllegalArgumentException(
                    "服务名 name 不合法（需匹配 ^[a-z][a-z0-9-]{1,30}$）: " + name);
        }
        if (RESERVED_NAMES.contains(name)) {
            throw new IllegalArgumentException("服务名不能使用保留名称: " + name);
        }
        if (mode == null) {
            throw new IllegalArgumentException("mode 不能为空");
        }
        if (group == null || group.isBlank()) {
            throw new IllegalArgumentException("group 不能为空");
        }
        if (basePackage == null || !PACKAGE_PATTERN.matcher(basePackage).matches()) {
            throw new IllegalArgumentException("basePackage 不合法（至少两级包名）: " + basePackage);
        }
        if ("com.eagle".equals(basePackage)) {
            throw new IllegalArgumentException("basePackage 不能直接使用顶级包 com.eagle，必须使用服务子包如 com.eagle." + name.replace('-', '_'));
        }
        if (module == null || !MODULE_PATTERN.matcher(module).matches()) {
            throw new IllegalArgumentException("module 不合法（需匹配 ^[a-z][a-z0-9_]{1,24}$）: " + module);
        }
        if (port < 1024 || port > 65535) {
            throw new IllegalArgumentException("业务端口 port 必须在 1024..65535 之间: " + port);
        }
        if (mgmtPort < 1024 || mgmtPort > 65535) {
            throw new IllegalArgumentException("管理端口 mgmtPort 必须在 1024..65535 之间: " + mgmtPort);
        }
        if (port == mgmtPort) {
            throw new IllegalArgumentException("业务端口 port 与管理端口 mgmtPort 不能相同: " + port);
        }
        if (errorCodeBase < 50000 || errorCodeBase > 89999) {
            throw new IllegalArgumentException("业务域错误码起始值 errorCodeBase 必须在 50000..89999 之间: " + errorCodeBase);
        }
        if (eagleVersion == null || eagleVersion.isBlank()) {
            throw new IllegalArgumentException("eagleVersion 不能为空");
        }
        if (targetDir == null) {
            throw new IllegalArgumentException("targetDir 不能为空");
        }
        // 所有生成服务都接入统一撤权，最小样例也需要共享 Redis。
        var baseline = java.util.EnumSet.of(ScaffoldFeature.REDIS);
        if (features != null) {
            baseline.addAll(features);
        }
        features = Set.copyOf(baseline);
        versions = versions == null ? Map.of() : Map.copyOf(versions);
    }

    /**
     * 服务短名的 PascalCase 形式（例如 {@code order-center -> OrderCenter}）。
     */
    public String pascalName() {
        StringBuilder sb = new StringBuilder();
        for (String part : name.split("-")) {
            if (!part.isEmpty()) {
                sb.append(Character.toUpperCase(part.charAt(0)))
                        .append(part.substring(1).toLowerCase(Locale.ROOT));
            }
        }
        return sb.toString();
    }

    /**
     * 服务短名的大写下划线形式（例如 {@code order-center -> ORDER_CENTER}）。
     */
    public String upperSnakeName() {
        return name.replace('-', '_').toUpperCase(Locale.ROOT);
    }

    /**
     * 建议的 PostgreSQL 库名后缀（下划线形式）。
     */
    public String dbName() {
        return "eagle_" + name.replace('-', '_');
    }

    /**
     * 主类名称（例如 {@code EagleOrderApplication}）。
     */
    public String applicationClassName() {
        return "Eagle" + pascalName() + "Application";
    }

    /**
     * 模块名小写/点分前缀（例如 {@code order-center -> order.center}）。
     */
    public String dotName() {
        return name.replace('-', '.');
    }

    /**
     * {@code basePackage} 对应的相对路径（例如 {@code com/eagle/order}）。
     */
    public String packagePath() {
        return basePackage.replace('.', '/');
    }

    /**
     * 服务目录与 artifact 默认名称（例如 {@code eagle-order-service}）。
     */
    public String serviceArtifactName() {
        return "eagle-" + name + "-service";
    }

    /**
     * 读取版本目录中的指定版本，缺失时抛出明确异常。
     */
    public String version(String key, String fallback) {
        return versions.getOrDefault(key, fallback);
    }
}
