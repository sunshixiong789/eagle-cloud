package com.eagle.build.scaffold;

import com.eagle.build.template.TemplateIdentity;
import javax.lang.model.SourceVersion;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** 创建封闭的 System 模块，不注册路由、权限或跨域契约。 */
public final class ModuleScaffold {
    private ModuleScaffold() {}

    public enum Level { L1, L2, L3 }

    public static void generate(Path source, String name, Level level) throws IOException {
        if (!name.matches("[a-z][a-z0-9]{1,39}") || SourceVersion.isKeyword(name)
                || List.of("config", "shared", "common").contains(name)) {
            throw new IllegalArgumentException("非法或保留的模块名");
        }
        var identity = TemplateIdentity.currentRepo();
        var base = identity.group() + ".system." + name;
        Path parent = source.toAbsolutePath().normalize();
        if (!parent.toRealPath().equals(parent)) {
            throw new IOException("源码根目录不能经过符号链接");
        }
        for (String part : (identity.group() + ".system").split("\\.")) {
            parent = parent.resolve(part);
            if (Files.isSymbolicLink(parent)) {
                throw new IOException("包目录不能经过符号链接");
            }
            if (!Files.exists(parent)) {
                Files.createDirectory(parent);
            }
        }
        Path module = Files.createDirectory(parent.resolve(name));
        Files.writeString(module.resolve("package-info.java"), "/** " + level + " 业务模块。 */\n"
                + "@org.springframework.modulith.ApplicationModule(allowedDependencies = {})\n"
                + "@org.jspecify.annotations.NullMarked\npackage " + base + ";\n", StandardOpenOption.CREATE_NEW);
        // 包内标记使尚无业务类型的模块也能被边界测试发现。
        String marker = name.substring(0, 1).toUpperCase(Locale.ROOT) + name.substring(1) + "Module";
        Files.writeString(module.resolve(marker + ".java"), "package " + base + ";\n\nfinal class "
                + marker + " {\n    private " + marker + "() {}\n}\n", StandardOpenOption.CREATE_NEW);
        var layers = new ArrayList<>(List.of("interfaces.dto", "application.service", "domain.model", "infrastructure"));
        if (level != Level.L1) {
            layers.addAll(List.of("domain.repository", "application.command"));
        }
        if (level == Level.L3) {
            layers.addAll(List.of("domain.port", "infrastructure.adapter", "domain.event"));
        }
        for (String layer : layers) {
            Path folder = Files.createDirectories(module.resolve(layer.replace('.', '/')));
            Files.writeString(folder.resolve("package-info.java"),
                    "@org.jspecify.annotations.NullMarked\npackage " + base + "." + layer + ";\n",
                    StandardOpenOption.CREATE_NEW);
        }
    }
}
