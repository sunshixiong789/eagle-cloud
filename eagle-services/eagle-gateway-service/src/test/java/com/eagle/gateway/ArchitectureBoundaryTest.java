package com.eagle.gateway;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * eagle-gateway-service 架构边界与响应式纯洁性验证(文件扫描)。
 *
 * <p>网关只负责路由 / 限流 / 鉴权透传,业务零侵入。本测试通过文件扫描禁止:
 * <ul>
 *   <li>网关代码 import 任何业务服务({@code com.eagle.auth} / {@code com.eagle.system})</li>
 *   <li>引入 Servlet / 阻塞式 HTTP 客户端 API</li>
 *   <li>在响应式链路上调用 {@code .block()} / {@code .blockFirst()} / {@code .blockLast()}</li>
 * </ul>
 *
 * <p>网关与业务服务的合法交互通道只有:
 * <ul>
 *   <li>HTTP 路由配置(yml / Consul)</li>
 *   <li>JWT claim(透传到下游)</li>
 *   <li>RedisRateLimiter 网关限流规则</li>
 * </ul>
 *
 * @author sunshixiong
 */
@DisplayName("Eagle Gateway 架构边界验证")
class ArchitectureBoundaryTest {

    private static final Path SRC_MAIN = Paths.get("src/main/java");

    private static final List<Pattern> FORBIDDEN_BUSINESS_IMPORTS = List.of(
            Pattern.compile("^import\\s+(static\\s+)?com\\.eagle\\.auth\\..*;"),
            Pattern.compile("^import\\s+(static\\s+)?com\\.eagle\\.system\\..*;")
    );

    private static final List<Pattern> FORBIDDEN_BLOCKING_IMPORTS = List.of(
            Pattern.compile("^import\\s+(static\\s+)?jakarta\\.servlet\\..*;"),
            Pattern.compile("^import\\s+(static\\s+)?org\\.springframework\\.web\\.servlet\\..*;"),
            Pattern.compile("^import\\s+(static\\s+)?org\\.springframework\\.web\\.client\\.RestClient(\\..*)?;"),
            Pattern.compile("^import\\s+(static\\s+)?org\\.springframework\\.web\\.client\\.RestTemplate(\\..*)?;")
    );

    private static final Pattern BLOCKING_OPERATOR = Pattern.compile("\\.(block|blockFirst|blockLast)\\s*\\(");

    @Test
    @DisplayName("gateway-service 不应 import 任何业务服务(auth / system)的代码")
    void shouldNotImportBusinessServicePackages() throws IOException {
        List<String> violations = scanImports(FORBIDDEN_BUSINESS_IMPORTS);
        if (!violations.isEmpty()) {
            fail("发现非法跨服务 import:\n  - " + String.join("\n  - ", violations));
        }
    }

    @Test
    @DisplayName("gateway-service 不应 import Servlet 或阻塞式 HTTP 客户端")
    void shouldNotImportServletOrBlockingClientPackages() throws IOException {
        List<String> violations = scanImports(FORBIDDEN_BLOCKING_IMPORTS);
        if (!violations.isEmpty()) {
            fail("发现非法阻塞/Servlet API import（见 rules/09-reactive-gateway.md）:\n  - "
                    + String.join("\n  - ", violations));
        }
    }

    @Test
    @DisplayName("gateway-service 不应调用 .block() / .blockFirst() / .blockLast()")
    void shouldNotCallBlockingReactorOperators() throws IOException {
        List<String> violations = new ArrayList<>();
        try (Stream<Path> stream = Files.walk(SRC_MAIN)) {
            stream.filter(p -> p.toString().endsWith(".java"))
                    .forEach(file -> scanBlockingCalls(file, violations));
        }
        if (!violations.isEmpty()) {
            fail("发现 Reactor 阻塞调用（见 rules/09-reactive-gateway.md）:\n  - "
                    + String.join("\n  - ", violations));
        }
    }

    @Test
    @DisplayName("源码根目录应存在")
    void srcMainShouldExist() {
        assertTrue(Files.isDirectory(SRC_MAIN),
                "src/main/java 不存在,工作目录是否正确? cwd="
                        + Paths.get("").toAbsolutePath());
    }

    private static List<String> scanImports(List<Pattern> patterns) throws IOException {
        List<String> violations = new ArrayList<>();
        try (Stream<Path> stream = Files.walk(SRC_MAIN)) {
            stream.filter(p -> p.toString().endsWith(".java"))
                    .forEach(file -> scanFileImports(file, patterns, violations));
        }
        return violations;
    }

    private static void scanFileImports(Path file, List<Pattern> patterns, List<String> violations) {
        try {
            List<String> lines = Files.readAllLines(file);
            for (int i = 0; i < lines.size(); i++) {
                String line = lines.get(i).trim();
                for (Pattern pattern : patterns) {
                    if (pattern.matcher(line).matches()) {
                        violations.add(file + ":" + (i + 1) + " → " + line);
                    }
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException("failed to read " + file, e);
        }
    }

    private static void scanBlockingCalls(Path file, List<String> violations) {
        try {
            String stripped = stripComments(Files.readString(file));
            String[] lines = stripped.split("\\R", -1);
            for (int i = 0; i < lines.length; i++) {
                if (BLOCKING_OPERATOR.matcher(lines[i]).find()) {
                    violations.add(file + ":" + (i + 1) + " → " + lines[i].trim());
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException("failed to read " + file, e);
        }
    }

    /**
     * 剥离 // 与 /* ... *\/ 注释，同时保留换行符以维持行号对齐。
     */
    private static String stripComments(String source) {
        StringBuilder out = new StringBuilder(source.length());
        int len = source.length();
        boolean inLineComment = false;
        boolean inBlockComment = false;
        boolean inString = false;
        for (int i = 0; i < len; i++) {
            char c = source.charAt(i);
            char next = i + 1 < len ? source.charAt(i + 1) : '\0';
            if (inLineComment) {
                if (c == '\n') {
                    inLineComment = false;
                    out.append(c);
                }
                continue;
            }
            if (inBlockComment) {
                if (c == '*' && next == '/') {
                    inBlockComment = false;
                    i++;
                } else if (c == '\n') {
                    out.append(c);
                }
                continue;
            }
            if (inString) {
                out.append(c);
                if (c == '\\' && i + 1 < len) {
                    out.append(next);
                    i++;
                } else if (c == '"') {
                    inString = false;
                }
                continue;
            }
            if (c == '"') {
                inString = true;
                out.append(c);
            } else if (c == '/' && next == '/') {
                inLineComment = true;
                i++;
            } else if (c == '/' && next == '*') {
                inBlockComment = true;
                i++;
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }
}
