package com.eagle.build.template;

import org.gradle.api.DefaultTask;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.Internal;
import org.gradle.api.tasks.OutputDirectory;
import org.gradle.api.tasks.TaskAction;
import org.gradle.process.ExecOperations;

import javax.inject.Inject;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

/**
 * Gradle 验证任务：端到端导出多级包名测试项目并运行全套构建与架构门禁，防止真源改动破坏模板导出能力。
 */
public abstract class VerifyProjectTemplateTask extends DefaultTask {

    @Inject
    protected abstract ExecOperations getExecOperations();

    @Input
    public abstract Property<Boolean> getOfflineBuild();

    @Internal
    public abstract DirectoryProperty getRepoRootDir();

    @OutputDirectory
    public abstract DirectoryProperty getSampleProjectDir();

    @TaskAction
    public void verify() throws IOException {
        Path repoRoot = getRepoRootDir().get().getAsFile().toPath();
        Path targetPath = getSampleProjectDir().get().getAsFile().toPath();

        TemplateIdentity source = TemplateIdentity.currentRepo();
        String sampleBrand = "acme".equals(source.brand()) ? "nova" : "acme";
        String pascalSample = Character.toUpperCase(sampleBrand.charAt(0)) + sampleBrand.substring(1);

        TemplateIdentity target = TemplateIdentity.derive(
                sampleBrand,
                "io.example." + sampleBrand,
                sampleBrand + "-cloud",
                pascalSample + " Cloud",
                sampleBrand + ".io"
        );

        ProjectTemplateSpec spec = new ProjectTemplateSpec(source, target, targetPath, true, false);
        ProjectTemplateExporter.ExportResult result = new ProjectTemplateExporter(repoRoot).export(spec);
        getLogger().lifecycle("模板回归验证导出完成: {} ({} 个文件，零残留审计通过)",
                result.targetDir(), result.fileCount());

        boolean isWindows = System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("win");
        String wrapper = isWindows
                ? targetPath.resolve("gradlew.bat").toString()
                : "./gradlew";
        String javaHomeProp = "-Dorg.gradle.java.home=" + System.getProperty("java.home");

        runGradle(targetPath, wrapper, javaHomeProp, List.of("-p", "build-logic", "test"));
        runGradle(targetPath, wrapper, javaHomeProp, List.of("verifyServiceTemplate", "verifyModuleTemplate"));
        runGradle(targetPath, wrapper, javaHomeProp, List.of("build", "jacocoTestCoverageVerification"));
    }

    private void runGradle(Path workingDir, String wrapper, String javaHomeProp, List<String> args) {
        getExecOperations().exec(exec -> {
            exec.setWorkingDir(workingDir.toFile());
            List<String> cmd = new java.util.ArrayList<>();
            cmd.add(wrapper);
            cmd.add("--no-daemon");
            cmd.add("--max-workers=2");
            if (getOfflineBuild().get()) {
                cmd.add("--offline");
            }
            cmd.add(javaHomeProp);
            cmd.addAll(args);
            exec.setCommandLine(cmd);
        });
    }
}
