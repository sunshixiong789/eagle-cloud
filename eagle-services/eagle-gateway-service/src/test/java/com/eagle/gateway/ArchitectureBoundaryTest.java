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
 * eagle-gateway-service 架构边界与 Servlet/WebMVC 纯洁性验证(文件扫描)。
 *
 * <p>网关只负责路由 / CORS / 请求增强 / 鉴权透传,业务零侵入。本测试通过文件扫描禁止:
 * <ul>
 *   <li>网关代码 import 任何业务服务({@code com.eagle.auth} / {@code com.eagle.system})</li>
 *   <li>引入 WebFlux / Reactor 响应式 API（全仓已收敛为 Servlet/WebMVC + 虚拟线程）</li>
 * </ul>
 *
 * <p>网关与业务服务的合法交互通道只有:
 * <ul>
 *   <li>HTTP 路由配置(yml / Consul)</li>
 *   <li>JWT claim(透传到下游)</li>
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

    private static final List<Pattern> FORBIDDEN_WEBFLUX_IMPORTS = List.of(
            Pattern.compile("^import\\s+(static\\s+)?org\\.springframework\\.web\\.reactive\\..*;"),
            Pattern.compile("^import\\s+(static\\s+)?org\\.springframework\\.web\\.server\\..*;"),
            Pattern.compile("^import\\s+(static\\s+)?reactor\\.core\\.publisher\\..*;"),
            Pattern.compile("^import\\s+(static\\s+)?org\\.springframework\\.cloud\\.gateway\\.filter\\.GlobalFilter;")
    );

    @Test
    @DisplayName("gateway-service 不应 import 任何业务服务(auth / system)的代码")
    void shouldNotImportBusinessServicePackages() throws IOException {
        List<String> violations = scanImports(FORBIDDEN_BUSINESS_IMPORTS);
        if (!violations.isEmpty()) {
            fail("发现非法跨服务 import:\n  - " + String.join("\n  - ", violations));
        }
    }

    @Test
    @DisplayName("gateway-service 不应 import WebFlux / Reactor 响应式包")
    void shouldNotImportWebFluxOrReactivePackages() throws IOException {
        List<String> violations = scanImports(FORBIDDEN_WEBFLUX_IMPORTS);
        if (!violations.isEmpty()) {
            fail("发现非法 WebFlux/Reactor API import（见 rules/09-gateway.md）:\n  - "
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
}
