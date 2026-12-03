package com.eagle.build.scaffold;

import org.gradle.api.DefaultTask;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.provider.MapProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.provider.ProviderFactory;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.Optional;
import org.gradle.api.tasks.TaskAction;
import org.gradle.api.tasks.options.Option;

import javax.inject.Inject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Gradle 任务：一键生成符合 Eagle Cloud 规范的新微服务工程（支持 {@code --flag} 与 {@code -Pkey=value}）。
 */
public abstract class ScaffoldServiceTask extends DefaultTask {

    private static final Pattern TOML_VERSION = Pattern.compile("^([A-Za-z0-9_.-]+)\\s*=\\s*\"([^\"]+)\"\\s*$");

    @Inject
    protected abstract ProviderFactory getProviders();

    @Input
    @Optional
    @Option(option = "name", description = "服务短名（例如 order、payment）")
    public abstract Property<String> getServiceName();

    @Input
    @Optional
    @Option(option = "mode", description = "生成模式：in-repo（默认）或 standalone")
    public abstract Property<String> getMode();

    @Input
    @Optional
    @Option(option = "group", description = "Maven group（默认 com.eagle）")
    public abstract Property<String> getGroupName();

    @Input
    @Optional
    @Option(option = "base-package", description = "Java 根包名（默认 com.eagle.<name>）")
    public abstract Property<String> getBasePackage();

    @Input
    @Optional
    @Option(option = "module", description = "首个 Spring Modulith 模块名（默认 core）")
    public abstract Property<String> getModuleName();

    @Input
    @Optional
    @Option(option = "port", description = "业务 HTTP 端口（默认 8083）")
    public abstract Property<String> getPort();

    @Input
    @Optional
    @Option(option = "mgmt-port", description = "隔离管理端口（默认 10000 + port）")
    public abstract Property<String> getMgmtPort();

    @Input
    @Optional
    @Option(option = "error-code-base", description = "业务域错误码起始值 50000..89999（默认 50000）")
    public abstract Property<String> getErrorCodeBase();

    @Input
    @Optional
    @Option(option = "features", description = "逗号分隔特性：jpa,redis,amqp,idempotency,id-generator,resilience,audit-log,encrypt,scheduler,outbox")
    public abstract Property<String> getFeatures();

    @Input
    @Optional
    @Option(option = "target-dir", description = "目标输出目录（相对当前仓库或绝对路径）")
    public abstract Property<String> getTargetDirPath();

    @Input
    @Optional
    @Option(option = "force", description = "目标目录非空时允许覆盖（true/false）")
    public abstract Property<Boolean> getForce();

    @Internal
    public abstract DirectoryProperty getRepoRootDir();

    @Input
    public abstract Property<String> getEagleVersion();

    @Input
    public abstract MapProperty<String, String> getCatalogVersions();

    @TaskAction
    public void generate() throws IOException {
        Path repoRoot = getRepoRootDir().get().getAsFile().toPath();
        String name = resolveOption(getServiceName(), "name", null);
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException(
                    "必须指定服务名，例如: ./gradlew scaffoldService -Pname=order 或 --name=order");
        }

        ScaffoldMode mode = ScaffoldMode.fromString(resolveOption(getMode(), "mode", "in-repo"));
        String group = resolveOption(getGroupName(), "group", "com.eagle");
        String defaultPackage = ("com.eagle".equals(group) ? "com.eagle." : group + ".")
                + name.replace('-', '_');
        String basePackage = resolveOption(getBasePackage(), "basePackage", defaultPackage);
        String module = resolveOption(getModuleName(), "module", "core");
        int port = Integer.parseInt(resolveOption(getPort(), "port", "8083"));
        int mgmtPort = Integer.parseInt(resolveOption(getMgmtPort(), "mgmtPort", Integer.toString(10000 + port)));
        int errorCodeBase = Integer.parseInt(resolveOption(getErrorCodeBase(), "errorCodeBase", "50000"));
        Set<ScaffoldFeature> features = ScaffoldFeature.parseCsv(resolveOption(getFeatures(), "features", ""));
        boolean force = resolveForce();

        String defaultTarget = mode == ScaffoldMode.IN_REPO
                ? "eagle-services/eagle-" + name + "-service"
                : "build/scaffold/eagle-" + name + "-service";
        String rawTarget = resolveOption(getTargetDirPath(), "targetDir", defaultTarget);
        Path targetPath = Path.of(rawTarget);
        Path resolvedTarget = targetPath.isAbsolute() ? targetPath : repoRoot.resolve(targetPath);

        Map<String, String> versions = new LinkedHashMap<>(getCatalogVersions().get());
        if (versions.isEmpty()) {
            versions.putAll(parseVersionsToml(repoRoot.resolve("gradle/libs.versions.toml")));
        }

        ScaffoldSpec spec = new ScaffoldSpec(
                name, mode, group, basePackage, module,
                port, mgmtPort, errorCodeBase, features,
                getEagleVersion().get(), versions, resolvedTarget, force);

        ServiceScaffoldGenerator.GenerateResult result = new ServiceScaffoldGenerator(repoRoot).generate(spec);
        getLogger().lifecycle("已生成微服务脚手架 [{}] 到: {} (共 {} 个文件)",
                spec.serviceArtifactName(), result.targetDir(), result.files().size());
        getLogger().lifecycle("\n--- 接入清单 ---\n{}", result.integrationChecklist());
    }

    private String resolveOption(Property<String> optionProp, String gradlePropName, String fallback) {
        if (optionProp.isPresent() && !optionProp.get().isBlank()) {
            return optionProp.get().trim();
        }
        String raw = getProviders().gradleProperty(gradlePropName).getOrNull();
        if (raw != null && !raw.isBlank()) {
            return raw.trim();
        }
        return fallback;
    }

    private boolean resolveForce() {
        if (getForce().isPresent()) {
            return getForce().get();
        }
        String raw = getProviders().gradleProperty("force").getOrNull();
        return raw != null && Boolean.parseBoolean(raw.trim());
    }

    /**
     * 从 {@code gradle/libs.versions.toml} 解析 {@code [versions]} 表。
     *
     * @param tomlPath 版本目录路径
     * @return 版本键值对
     * @throws IOException 读取失败
     */
    public static Map<String, String> parseVersionsToml(Path tomlPath) throws IOException {
        Map<String, String> versions = new LinkedHashMap<>();
        if (!Files.exists(tomlPath)) {
            return versions;
        }
        boolean inVersions = false;
        for (String rawLine : Files.readAllLines(tomlPath, StandardCharsets.UTF_8)) {
            String line = rawLine.trim();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            if (line.startsWith("[")) {
                inVersions = "[versions]".equals(line);
                continue;
            }
            if (!inVersions) {
                continue;
            }
            Matcher matcher = TOML_VERSION.matcher(line);
            if (matcher.matches()) {
                versions.put(matcher.group(1), matcher.group(2));
            }
        }
        return versions;
    }
}
