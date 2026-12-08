package com.eagle.build.template;

import org.gradle.api.DefaultTask;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.provider.ProviderFactory;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.Optional;
import org.gradle.api.tasks.TaskAction;
import org.gradle.api.tasks.options.Option;

import javax.inject.Inject;
import java.io.IOException;
import java.nio.file.Path;

/**
 * Gradle 任务：将当前仓库干净导出为完全独立的新项目模板仓库（支持 {@code --flag} 与 {@code -Pkey=value}）。
 */
public abstract class ExportProjectTemplateTask extends DefaultTask {

    @Inject
    protected abstract ProviderFactory getProviders();

    @Input
    @Optional
    @Option(option = "brand", description = "目标项目单段小写品牌标识（如 nova、acme）")
    public abstract Property<String> getBrand();

    @Input
    @Optional
    @Option(option = "target", description = "目标输出目录（绝对路径或相对当前仓库路径）")
    public abstract Property<String> getTargetDirPath();

    @Input
    @Optional
    @Option(option = "group", description = "Maven group 与 Java 根包名（默认 com.<brand>）")
    public abstract Property<String> getGroupName();

    @Input
    @Optional
    @Option(option = "repo-name", description = "新仓库与根工程名（默认 <brand>-cloud）")
    public abstract Property<String> getRepoName();

    @Input
    @Optional
    @Option(option = "display-name", description = "文档与 Banner 展示名称（默认 <Pascal> Cloud）")
    public abstract Property<String> getDisplayName();

    @Input
    @Optional
    @Option(option = "domain", description = "主域名（默认 <brand>.com）")
    public abstract Property<String> getDomain();

    @Input
    @Optional
    @Option(option = "init-git", description = "导出完成后在新目录执行 git init（true/false）")
    public abstract Property<Boolean> getInitGit();

    @Input
    @Optional
    @Option(option = "force", description = "目标目录非空时允许清空覆盖（true/false）")
    public abstract Property<Boolean> getForce();

    @Internal
    public abstract DirectoryProperty getRepoRootDir();

    @TaskAction
    public void exportProject() throws IOException {
        Path repoRoot = getRepoRootDir().get().getAsFile().toPath();

        String brand = resolveOption(getBrand(), "brand", null);
        if (brand == null) {
            throw new IllegalArgumentException(
                    "必须指定目标品牌标识，例如: ./gradlew exportProjectTemplate --brand=nova --target=../nova-cloud");
        }

        String rawTarget = resolveOption(getTargetDirPath(), "target", null);
        if (rawTarget == null) {
            rawTarget = resolveOption(getTargetDirPath(), "targetDir", null);
        }
        if (rawTarget == null) {
            throw new IllegalArgumentException(
                    "必须指定目标输出目录，例如: ./gradlew exportProjectTemplate --brand=" + brand
                            + " --target=../" + brand + "-cloud");
        }

        Path targetInput = Path.of(rawTarget);
        Path targetPath = targetInput.isAbsolute() ? targetInput : repoRoot.resolve(targetInput);

        TemplateIdentity source = TemplateIdentity.currentRepo();
        TemplateIdentity target = TemplateIdentity.derive(
                brand,
                resolveOption(getGroupName(), "group", null),
                resolveOption(getRepoName(), "repoName", null),
                resolveOption(getDisplayName(), "displayName", null),
                resolveOption(getDomain(), "domain", null)
        );

        boolean force = resolveBoolean(getForce(), "force");
        boolean initGit = resolveBoolean(getInitGit(), "initGit");

        ProjectTemplateSpec spec = new ProjectTemplateSpec(source, target, targetPath, force, initGit);
        ProjectTemplateExporter.ExportResult result = new ProjectTemplateExporter(repoRoot).export(spec);

        getLogger().lifecycle(
                "已导出独立项目 [{}] 到: {} (共 {} 个文件，其中 {} 个二进制文件，{} 个启动 Banner 已重绘，零残留审计通过)",
                target.repoName(),
                result.targetDir(),
                result.fileCount(),
                result.binaryFileCount(),
                result.rewrittenBannerCount());
        if (result.gitInitialized()) {
            getLogger().lifecycle("已在目标目录初始化 Git 仓库。");
        }
        getLogger().lifecycle("""

                --- 下一步建议 ---
                1. 进入新目录运行离线门禁验证:
                   cd {}
                   ./gradlew -p build-logic test && ./gradlew checkstyleMain test
                2. 生产部署前请务必替换开发态 JWT 密钥库 ({}-services/{}-auth-service/src/main/resources/jwt-keystore.p12)
                """, result.targetDir(), target.brand(), target.brand());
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

    private boolean resolveBoolean(Property<Boolean> optionProp, String gradlePropName) {
        if (optionProp.isPresent()) {
            return optionProp.get();
        }
        String raw = getProviders().gradleProperty(gradlePropName).getOrNull();
        return raw != null && Boolean.parseBoolean(raw.trim());
    }
}
