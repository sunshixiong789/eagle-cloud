package com.eagle.build.template;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.PosixFilePermission;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * 整仓项目模板导出引擎。
 *
 * <p>基于当前真源仓库的 Git 跟踪文件清单进行干净导出：按顺序重写 Gradle 插件别名、多级包路径、
 * 仓库名、域名与品牌前缀，跳过二进制文件并重绘 {@code banner.txt}，最后执行全仓零残留审计。
 */
public final class ProjectTemplateExporter {

    private static final Set<String> BINARY_EXTENSIONS = Set.of(
            ".jar", ".p12", ".jks", ".ico", ".png", ".jpg", ".jpeg", ".gif", ".webp",
            ".pdf", ".zip", ".gz", ".tar", ".class", ".bin", ".woff", ".woff2", ".ttf", ".eot"
    );

    private static final Set<String> FALLBACK_ALWAYS_SKIP_DIRS = Set.of(
            ".git", ".gradle", "node_modules"
    );

    private static final Set<String> FALLBACK_BUILD_OUTPUT_DIRS = Set.of(
            "build", "out"
    );

    private static final Set<String> FALLBACK_SKIP_FILE_NAMES = Set.of(
            ".DS_Store", "gradle.properties", ".env", ".env.local", ".env.dev", ".env.prod"
    );

    private static final int MAX_AUDIT_FINDINGS = 30;

    private final Path repoRoot;

    /**
     * 导出结果摘要。
     *
     * @param targetDir            导出目标根目录
     * @param fileCount            总导出文件数
     * @param binaryFileCount      按字节原样拷贝的二进制文件数
     * @param rewrittenBannerCount 重绘的 {@code banner.txt} 数量
     * @param gitInitialized       是否已初始化 Git 仓库
     */
    public record ExportResult(
            Path targetDir,
            int fileCount,
            int binaryFileCount,
            int rewrittenBannerCount,
            boolean gitInitialized
    ) {
    }

    /**
     * 构造绑定指定源仓库根目录的导出器。
     *
     * @param repoRoot 源仓库根目录
     */
    public ProjectTemplateExporter(Path repoRoot) {
        if (repoRoot == null) {
            throw new IllegalArgumentException("repoRoot 不能为空");
        }
        this.repoRoot = repoRoot.toAbsolutePath().normalize();
    }

    /**
     * 按规格将源仓库导出为完全去源标识化的独立项目。
     *
     * @param spec 导出规格
     * @return 导出结果统计
     * @throws IOException 读写或外部命令执行异常
     */
    public ExportResult export(ProjectTemplateSpec spec) throws IOException {
        if (spec == null) {
            throw new IllegalArgumentException("spec 不能为空");
        }
        Path targetDir = spec.targetDir().toAbsolutePath().normalize();
        validateTargetDir(targetDir, spec.force());

        if (Files.exists(targetDir) && spec.force()) {
            deleteRecursively(targetDir);
        }
        Files.createDirectories(targetDir);

        List<String> relativePaths = collectSourceFiles();
        if (relativePaths.isEmpty()) {
            throw new IllegalStateException("未在源仓库中找到可导出的文件: " + repoRoot);
        }

        TemplateIdentity src = spec.source();
        TemplateIdentity dst = spec.target();
        Set<String> seenTargets = new HashSet<>();
        int binaryCount = 0;
        int bannerCount = 0;

        for (String relUnixPath : relativePaths) {
            // 独立 Java 模板不携带前端工程或依赖两端的命令、工作流及 AI 规则。
            if (relUnixPath.startsWith("web/") || relUnixPath.startsWith(".github/workflows/web-")
                    || relUnixPath.equals(".github/workflows/pr-ci.yml")
                    || relUnixPath.startsWith("deploy/fullstack/") || relUnixPath.equals("Makefile")
                    || relUnixPath.equals(".githooks/pre-commit") || relUnixPath.equals("docs/fullstack.md")
                    || relUnixPath.equals(".ignore")
                    || relUnixPath.startsWith(".agents/skills/eagle-fullstack-feature/")
                    || relUnixPath.startsWith(".agents/skills/eagle-contract-sync/")
                    || relUnixPath.startsWith(".agents/skills/eagle-web-module/")) {
                continue;
            }
            Path srcFile = repoRoot.resolve(relUnixPath);
            if (!Files.isRegularFile(srcFile)) {
                continue;
            }
            String rewrittenRel = rewriteRelativePath(relUnixPath, src, dst);
            if (!seenTargets.add(rewrittenRel)) {
                throw new IllegalStateException("路径重写产生目标文件冲突: " + rewrittenRel + " (源自 " + relUnixPath + ")");
            }

            Path dstFile = targetDir.resolve(rewrittenRel);
            if (dstFile.getParent() != null) {
                Files.createDirectories(dstFile.getParent());
            }

            if (isBinaryFile(srcFile, relUnixPath)) {
                Files.copy(srcFile, dstFile, StandardCopyOption.REPLACE_EXISTING);
                binaryCount++;
            } else if (isBannerFile(relUnixPath)) {
                Files.writeString(dstFile, renderBanner(dst), StandardCharsets.UTF_8);
                bannerCount++;
            } else {
                String content = Files.readString(srcFile, StandardCharsets.UTF_8);
                if (relUnixPath.endsWith(".md")) {
                    content = content.replaceAll("(?m)^[^\\r\\n]*<!-- fullstack-line -->[^\\r\\n]*(?:\\r?\\n)?", "");
                    content = content.replaceAll("(?s)<!-- fullstack:start -->.*?<!-- fullstack:end -->", "");
                } else if (relUnixPath.equals(".github/workflows/ci.yml")) {
                    content = content.replaceAll("(?m)^  workflow_call:$", "  pull_request:");
                    content = content.replaceAll("(?m)^    paths-ignore:\\r?\\n      - 'web/\\*\\*'\\r?\\n", "");
                    content = content.replaceAll("(?m)^      - 'web/\\*\\*'\\r?\\n", "");
                    content = content.replaceAll("(?m)^          skip-dirs: 'web'\\r?\\n", "");
                } else if (relUnixPath.equals(".gitignore")) {
                    content = content.replaceAll("(?m)^/\\.turbo/\\r?\\n", "");
                }
                String rewrittenContent = rewriteContent(content, src, dst);
                Files.writeString(dstFile, rewrittenContent, StandardCharsets.UTF_8);
            }

            preserveExecutableFlag(srcFile, dstFile);
        }

        auditNoResiduals(targetDir, src);

        boolean gitInitialized = false;
        if (spec.initGit()) {
            runGitInit(targetDir);
            gitInitialized = true;
        }

        return new ExportResult(targetDir, seenTargets.size(), binaryCount, bannerCount, gitInitialized);
    }

    /**
     * 按确定顺序重写相对路径（支持多级包名、Gradle 插件别名与大小写标识）。
     *
     * @param unixPath 规范化后的相对路径（使用 {@code /} 分隔）
     * @param src      源标识
     * @param dst      目标标识
     * @return 重写后的相对路径
     */
    static String rewriteRelativePath(String unixPath, TemplateIdentity src, TemplateIdentity dst) {
        String result = unixPath;

        // 1. Gradle 对外插件别名文件名：com.eagle.service.gradle -> io.acme.nova.service.gradle
        Pattern pluginAliasFile = Pattern.compile(
                "(^|.*/)" + Pattern.quote(src.group()) + "\\.([^/]+\\.gradle)$");
        Matcher pluginMatcher = pluginAliasFile.matcher(result);
        if (pluginMatcher.matches()) {
            result = pluginMatcher.group(1) + dst.group() + "." + pluginMatcher.group(2);
        }

        // 2. 多级包路径段：com/eagle -> io/acme/nova
        Pattern packageSegment = Pattern.compile("(?<=^|/)" + Pattern.quote(src.groupPath()) + "(?=/|$)");
        result = packageSegment.matcher(result).replaceAll(Matcher.quoteReplacement(dst.groupPath()));

        // 3. 仓库名路径段
        result = result.replace(src.repoName(), dst.repoName());

        // 4. 品牌名不同大小写形态
        result = result.replace(src.pascalBrand(), dst.pascalBrand());
        result = result.replace(src.brand(), dst.brand());
        result = result.replace(src.upperBrand(), dst.upperBrand());
        return result;
    }

    /**
     * 按从具体到通用的严格顺序重写文本文件内容，避免短匹配破坏长标识符。
     *
     * @param content 源文本
     * @param src     源标识
     * @param dst     目标标识
     * @return 重写后的文本
     */
    static String rewriteContent(String content, TemplateIdentity src, TemplateIdentity dst) {
        String result = content;
        result = result.replace(src.checkstylePathRegex(), dst.checkstylePathRegex());
        result = result.replace(src.javaRegexEscapedGroup(), dst.javaRegexEscapedGroup());
        result = result.replace(src.singleRegexEscapedGroup(), dst.singleRegexEscapedGroup());
        result = result.replace(src.group(), dst.group());
        result = result.replace(src.groupPath(), dst.groupPath());
        result = result.replace(src.repoName(), dst.repoName());
        result = result.replace(src.displayName(), dst.displayName());
        result = result.replace(src.pascalBrand() + " Enterprise Platform", dst.displayName());
        result = result.replace(src.domain(), dst.domain());
        if (!src.cloudDomain().equals(src.domain())) {
            result = result.replace(src.cloudDomain(), dst.cloudDomain());
        }
        result = result.replace(src.upperBrand(), dst.upperBrand());
        result = result.replace(src.pascalBrand(), dst.pascalBrand());
        result = result.replace(src.brand(), dst.brand());
        return result;
    }

    private void validateTargetDir(Path targetDir, boolean force) throws IOException {
        if (targetDir.equals(repoRoot) || repoRoot.startsWith(targetDir)) {
            throw new IllegalArgumentException("targetDir 不能指向当前源仓库自身或其上级目录: " + targetDir);
        }
        if (targetDir.startsWith(repoRoot)) {
            Path buildDir = repoRoot.resolve("build");
            if (!targetDir.startsWith(buildDir)) {
                throw new IllegalArgumentException(
                        "targetDir 不能放在源仓库内部（仅允许放在 build/ 下用于回归验证）: " + targetDir);
            }
        }
        if (Files.exists(targetDir)) {
            if (!Files.isDirectory(targetDir)) {
                throw new IllegalStateException("targetDir 已存在且不是目录: " + targetDir);
            }
            try (Stream<Path> entries = Files.list(targetDir)) {
                if (entries.findAny().isPresent() && !force) {
                    throw new IllegalStateException(
                            "目标目录非空，请换一个空目录或附加 --force / -Pforce=true 覆盖: " + targetDir);
                }
            }
        }
    }

    private List<String> collectSourceFiles() throws IOException {
        if (Files.exists(repoRoot.resolve(".git"))) {
            return collectFromGit();
        }
        return collectFromFilesystemFallback();
    }

    private List<String> collectFromGit() throws IOException {
        ProcessBuilder pb = new ProcessBuilder(
                "git", "-c", "core.quotepath=false", "-C", repoRoot.toString(), "ls-files", "-z");
        pb.redirectErrorStream(false);
        Process process = pb.start();
        byte[] stdout = readAllBytes(process.getInputStream());
        byte[] stderr = readAllBytes(process.getErrorStream());
        int exitCode;
        try {
            exitCode = process.waitFor();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("等待 git ls-files 被中断", e);
        }
        if (exitCode != 0) {
            String err = new String(stderr, StandardCharsets.UTF_8);
            throw new IOException("git ls-files 执行失败 (exit=" + exitCode + "): " + err);
        }

        Set<String> paths = new LinkedHashSet<>();
        int start = 0;
        for (int i = 0; i < stdout.length; i++) {
            if (stdout[i] == 0) {
                if (i > start) {
                    String entry = new String(stdout, start, i - start, StandardCharsets.UTF_8).replace('\\', '/');
                    if (Files.isRegularFile(repoRoot.resolve(entry))) {
                        paths.add(entry);
                    }
                }
                start = i + 1;
            }
        }
        if (start < stdout.length) {
            String entry = new String(stdout, start, stdout.length - start, StandardCharsets.UTF_8).replace('\\', '/');
            if (Files.isRegularFile(repoRoot.resolve(entry))) {
                paths.add(entry);
            }
        }
        return new ArrayList<>(paths);
    }

    private List<String> collectFromFilesystemFallback() throws IOException {
        List<String> paths = new ArrayList<>();
        Files.walkFileTree(repoRoot, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                if (dir.equals(repoRoot)) {
                    return FileVisitResult.CONTINUE;
                }
                String name = dir.getFileName().toString();
                if (dir.equals(repoRoot.resolve("web")) || FALLBACK_ALWAYS_SKIP_DIRS.contains(name)) {
                    return FileVisitResult.SKIP_SUBTREE;
                }
                if (FALLBACK_BUILD_OUTPUT_DIRS.contains(name)) {
                    String rel = repoRoot.relativize(dir).toString().replace('\\', '/');
                    // 仅跳过 Gradle/IDE 构建输出目录，避免误伤 Java 包目录（如 .../src/main/java/com/eagle/build）
                    if (!rel.startsWith("src/") && !rel.contains("/src/")) {
                        return FileVisitResult.SKIP_SUBTREE;
                    }
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                String rel = repoRoot.relativize(file).toString().replace('\\', '/');
                String fileName = file.getFileName().toString();
                if (FALLBACK_SKIP_FILE_NAMES.contains(fileName)
                        || fileName.endsWith(".iml")
                        || fileName.endsWith(".p8")) {
                    return FileVisitResult.CONTINUE;
                }
                if (rel.startsWith(".idea/") && !rel.startsWith(".idea/dictionaries/")) {
                    return FileVisitResult.CONTINUE;
                }
                paths.add(rel);
                return FileVisitResult.CONTINUE;
            }
        });
        paths.sort(String::compareTo);
        return paths;
    }

    private static boolean isBinaryFile(Path file, String unixPath) throws IOException {
        String lower = unixPath.toLowerCase(Locale.ROOT);
        for (String ext : BINARY_EXTENSIONS) {
            if (lower.endsWith(ext)) {
                return true;
            }
        }
        byte[] buffer = new byte[8192];
        try (InputStream in = Files.newInputStream(file)) {
            int read = in.read(buffer);
            for (int i = 0; i < read; i++) {
                if (buffer[i] == 0) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean isBannerFile(String unixPath) {
        return "banner.txt".equals(unixPath) || unixPath.endsWith("/src/main/resources/banner.txt");
    }

    private static String renderBanner(TemplateIdentity dst) {
        return """

                ${AnsiColor.BRIGHT_CYAN}
                ============================================================
                  %s  ::  %s
                ============================================================
                ${AnsiColor.DEFAULT}
                ${AnsiColor.BRIGHT_GREEN}::  %s  ::  ${AnsiColor.BRIGHT_BLACK}(v1.0.0)${AnsiColor.DEFAULT}
                ${AnsiColor.BRIGHT_GREEN}::  Spring Boot  ::  ${AnsiColor.BRIGHT_BLACK}(${spring-boot.version})${AnsiColor.DEFAULT}
                ${AnsiColor.BRIGHT_GREEN}::  Java         ::  ${AnsiColor.BRIGHT_BLACK}(${java.version})${AnsiColor.DEFAULT}
                """.formatted(dst.upperBrand(), dst.displayName(), dst.displayName());
    }

    private static void preserveExecutableFlag(Path srcFile, Path dstFile) {
        try {
            Set<PosixFilePermission> perms = Files.getPosixFilePermissions(srcFile);
            if (perms.contains(PosixFilePermission.OWNER_EXECUTE)) {
                Files.setPosixFilePermissions(dstFile, perms);
                return;
            }
        } catch (UnsupportedOperationException | IOException ignored) {
            // 非 POSIX 文件系统回退到 File.setExecutable
        }
        if (Files.isExecutable(srcFile)) {
            dstFile.toFile().setExecutable(true, false);
        }
    }

    private static void auditNoResiduals(Path targetDir, TemplateIdentity src) throws IOException {
        String needle = src.brand().toLowerCase(Locale.ROOT);
        List<String> findings = new ArrayList<>();

        Files.walkFileTree(targetDir, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                if (findings.size() >= MAX_AUDIT_FINDINGS) {
                    return FileVisitResult.TERMINATE;
                }
                String rel = targetDir.relativize(file).toString().replace('\\', '/');
                if (rel.toLowerCase(Locale.ROOT).contains(needle)) {
                    findings.add(rel + ": [path contains '" + src.brand() + "']");
                }
                if (!isBinaryFile(file, rel)) {
                    List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
                    for (int i = 0; i < lines.size() && findings.size() < MAX_AUDIT_FINDINGS; i++) {
                        String line = lines.get(i);
                        if (line.toLowerCase(Locale.ROOT).contains(needle)) {
                            String trimmed = line.trim();
                            if (trimmed.length() > 140) {
                                trimmed = trimmed.substring(0, 140) + "...";
                            }
                            findings.add(rel + ":" + (i + 1) + ": " + trimmed);
                        }
                    }
                }
                return FileVisitResult.CONTINUE;
            }
        });

        if (!findings.isEmpty()) {
            throw new IllegalStateException(
                    "导出后零残留审计失败，仍检测到 '" + src.brand() + "' 残留（最多展示 "
                            + MAX_AUDIT_FINDINGS + " 条）:\n  - " + String.join("\n  - ", findings));
        }
    }

    private static void runGitInit(Path targetDir) throws IOException {
        ProcessBuilder pb = new ProcessBuilder("git", "init");
        pb.directory(targetDir.toFile());
        pb.redirectErrorStream(true);
        Process process = pb.start();
        byte[] output = readAllBytes(process.getInputStream());
        try {
            int exit = process.waitFor();
            if (exit != 0) {
                throw new IOException("git init 执行失败 (exit=" + exit + "): "
                        + new String(output, StandardCharsets.UTF_8));
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("等待 git init 被中断", e);
        }
    }

    private static void deleteRecursively(Path dir) throws IOException {
        try (Stream<Path> walk = Files.walk(dir)) {
            List<Path> paths = walk.sorted(Comparator.reverseOrder()).toList();
            for (Path p : paths) {
                Files.deleteIfExists(p);
            }
        }
    }

    private static byte[] readAllBytes(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        in.transferTo(out);
        return out.toByteArray();
    }
}
