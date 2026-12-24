package com.eagle.openapi.config;

import com.eagle.common.constant.SecurityConstants;
import com.eagle.common.web.ApiDeprecation;
import com.eagle.openapi.contract.JSpecifyRecordModelConverter;
import com.eagle.openapi.properties.OpenApiProperties;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.Paths;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.info.License;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.security.OAuthFlow;
import io.swagger.v3.oas.models.security.OAuthFlows;
import io.swagger.v3.oas.models.security.Scopes;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.servers.Server;
import org.jspecify.annotations.Nullable;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springdoc.core.customizers.OperationCustomizer;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.method.HandlerMethod;

import java.lang.annotation.Annotation;
import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Eagle OpenAPI 自动配置。
 *
 * <p>提供统一的 Swagger/OpenAPI 配置与面向 AI 编程的机器可读契约元数据扩展：
 * <ul>
 *   <li>Bearer Token 直接输入与 OAuth2 授权码（PKCE）流程</li>
 *   <li>自动从 {@code @PreAuthorize} 提取角色说明并写入结构化 {@code x-eagle-auth} 扩展</li>
 *   <li>自动识别幂等性、Spring Data 0-based 分页、错误码提示与操作风险等级（{@code x-eagle-*}）</li>
 *   <li>自动将 JSpecify {@code @NullMarked}/{@code @Nullable} 同步到 {@code record} DTO Schema</li>
 *   <li>自动剔除 {@code /internal/**} 内部契约并稳定化重载方法的 {@code operationId}</li>
 * </ul>
 *
 * @author eagle
 */
@AutoConfiguration
@ConditionalOnClass(io.swagger.v3.oas.models.OpenAPI.class)
@EnableConfigurationProperties(OpenApiProperties.class)
public class EagleOpenApiAutoConfiguration {

    public static final String EXT_AUTH = "x-eagle-auth";
    public static final String EXT_IDEMPOTENT = "x-eagle-idempotent";
    public static final String EXT_PAGINATION = "x-eagle-pagination";
    public static final String EXT_ERRORS = "x-eagle-errors";
    public static final String EXT_RISK = "x-eagle-risk";

    private static final String BEARER_AUTH = "BearerAuth";
    private static final String OAUTH2 = "OAuth2";
    private static final String IDEMPOTENT_ANNOTATION_NAME = "com.eagle.idempotency.annotation.Idempotent";
    private static final Pattern HAS_ROLE_PATTERN = Pattern.compile("hasRole\\('([\\w-]+)'\\)");
    private static final Pattern HAS_ANY_ROLE_PATTERN = Pattern.compile("hasAnyRole\\(([^)]+)\\)");
    private static final Pattern QUOTED_TOKEN_PATTERN = Pattern.compile("'([\\w-]+)'");
    private static final Pattern ERROR_HINT_PATTERN = Pattern.compile("([A-Z][A-Z0-9_]{2,})\\((\\d{4,6})\\)");
    private static final Pattern NUMERIC_SUFFIX_PATTERN = Pattern.compile("^(.+)_\\d+$");

    private final OpenApiProperties properties;

    public EagleOpenApiAutoConfiguration(OpenApiProperties properties) {
        this.properties = properties;
    }

    /**
     * 配置 OpenAPI 基础信息与安全方案。
     */
    @Bean
    @ConditionalOnMissingBean
    public OpenAPI customOpenApi() {
        return new OpenAPI()
                // servers 显式置为相对路径 "/"，覆盖 SpringDoc 根据请求 URL 自动生成的内网绝对地址。
                // 通过网关聚合访问时 Swagger UI 加载 doc 的 origin 即 gateway host，
                // Try-it-out 调用前缀自动随 origin 走；直接访问下游服务时同理用本地 host。
                // Controller 路径本身已含 /api/{alias} 前缀，server.url 不需要重复。
                .servers(List.of(new Server().url("/")))
                .info(new Info()
                        .title(properties.getTitle())
                        .version(properties.getVersion())
                        .description(apiDescription())
                        .license(new License().name("Apache 2.0").url("https://springdoc.org")))
                .components(new Components()
                        .addSecuritySchemes(BEARER_AUTH, bearerScheme())
                        .addSecuritySchemes(OAUTH2, oauth2Scheme()))
                .addSecurityItem(new SecurityRequirement()
                        .addList(BEARER_AUTH)
                        .addList(OAUTH2, List.of("openid", "profile")));
    }

    /**
     * 自动解析 {@code @PreAuthorize} 注解，将角色要求写入文档描述并附带结构化 {@code x-eagle-auth} 扩展，公开端点去掉锁图标。
     */
    @Bean
    @ConditionalOnMissingBean(name = "preAuthorizeOperationCustomizer")
    public OperationCustomizer preAuthorizeOperationCustomizer() {
        return (operation, handlerMethod) -> {
            PreAuthorize preAuthorize = AnnotatedElementUtils.findMergedAnnotation(
                    handlerMethod.getMethod(), PreAuthorize.class);
            if (preAuthorize == null) {
                preAuthorize = AnnotatedElementUtils.findMergedAnnotation(
                        handlerMethod.getBeanType(), PreAuthorize.class);
            }
            if (preAuthorize == null) {
                return operation;
            }

            String value = preAuthorize.value();
            Map<String, Object> authMeta = buildAuthExtension(value);
            operation.addExtension(EXT_AUTH, authMeta);

            if (Boolean.TRUE.equals(authMeta.get("public"))) {
                operation.setSecurity(List.of());
                appendDescription(operation, "🔓 公开接口，无需认证");
                return operation;
            }

            String roleDesc = extractRoleDescription(value);
            if (roleDesc != null) {
                appendDescription(operation, "🔒 " + roleDesc);
            }

            return operation;
        };
    }

    /**
     * 补充面向前端与 AI 编程的结构化契约元数据（{@code x-eagle-auth} 默认值、{@code x-eagle-idempotent}、
     * {@code x-eagle-pagination}、{@code x-eagle-errors}、{@code x-eagle-risk}）。
     */
    @Bean
    @ConditionalOnMissingBean(name = "apiContractMetadataOperationCustomizer")
    public OperationCustomizer apiContractMetadataOperationCustomizer() {
        return (operation, handlerMethod) -> {
            ensureDefaultAuthExtension(operation, handlerMethod);
            attachIdempotencyExtension(operation, handlerMethod);
            attachPaginationExtension(operation, handlerMethod);
            attachErrorHintsExtension(operation);
            attachRiskExtension(operation, handlerMethod);
            return operation;
        };
    }

    /**
     * 自动将 JSpecify {@code @NullMarked}/{@code @Nullable} 同步至 Java {@code record} DTO Schema。
     */
    @Bean
    @ConditionalOnMissingBean(JSpecifyRecordModelConverter.class)
    public JSpecifyRecordModelConverter jSpecifyRecordModelConverter() {
        return new JSpecifyRecordModelConverter();
    }

    /**
     * 默认从 OpenAPI 文档中剔除 {@code /internal/**} 内部服务接口，避免向公网或 Swagger UI 暴露内部契约。
     */
    @Bean
    @ConditionalOnMissingBean(name = "internalPathFilteringOpenApiCustomizer")
    public OpenApiCustomizer internalPathFilteringOpenApiCustomizer() {
        return openApi -> {
            if (!properties.isExcludeInternalPaths()) {
                return;
            }
            Paths paths = openApi.getPaths();
            if (paths != null) {
                paths.keySet().removeIf(path -> path.equals("/internal") || path.startsWith("/internal/"));
            }
        };
    }

    /**
     * 稳定化重载方法生成的 {@code operationId}（消除依赖反射顺序的 {@code _1}/{@code _2} 后缀），
     * 确保跨 JVM 的离线 OpenAPI 快照与前端生成代码完全确定。
     */
    @Bean
    @ConditionalOnMissingBean(name = "deterministicOperationIdOpenApiCustomizer")
    public OpenApiCustomizer deterministicOperationIdOpenApiCustomizer() {
        return openApi -> {
            Paths paths = openApi.getPaths();
            if (paths == null || paths.isEmpty()) {
                return;
            }
            record OpRef(String path, PathItem.HttpMethod method, Operation operation, String baseId) {
            }
            List<OpRef> refs = new ArrayList<>();
            Map<String, List<OpRef>> byBaseId = new TreeMap<>();
            for (var pathEntry : new TreeMap<>(paths).entrySet()) {
                PathItem item = pathEntry.getValue();
                if (item == null) {
                    continue;
                }
                for (var opEntry : new TreeMap<>(item.readOperationsMap()).entrySet()) {
                    Operation op = opEntry.getValue();
                    if (op == null || op.getOperationId() == null || op.getOperationId().isBlank()) {
                        continue;
                    }
                    String baseId = stripNumericSuffix(op.getOperationId());
                    OpRef ref = new OpRef(pathEntry.getKey(), opEntry.getKey(), op, baseId);
                    refs.add(ref);
                    byBaseId.computeIfAbsent(baseId, ignored -> new ArrayList<>()).add(ref);
                }
            }

            Set<String> usedIds = new LinkedHashSet<>();
            for (var entry : byBaseId.entrySet()) {
                List<OpRef> group = entry.getValue();
                if (group.size() == 1) {
                    OpRef single = group.getFirst();
                    String id = single.baseId();
                    single.operation().setOperationId(id);
                    usedIds.add(id);
                }
            }
            for (var entry : byBaseId.entrySet()) {
                List<OpRef> group = entry.getValue();
                if (group.size() <= 1) {
                    continue;
                }
                group.sort(Comparator.comparing(OpRef::path).thenComparing(r -> r.method().name()));
                for (OpRef ref : group) {
                    String candidate = buildDeterministicOperationId(ref.method(), ref.path(), ref.baseId());
                    String unique = candidate;
                    int counter = 2;
                    while (usedIds.contains(unique)) {
                        unique = candidate + counter;
                        counter++;
                    }
                    ref.operation().setOperationId(unique);
                    usedIds.add(unique);
                }
            }
        };
    }

    /**
     * 自动解析控制器或方法上的 {@link ApiDeprecation} / {@link Deprecated}，设置 OpenAPI {@code deprecated=true}
     * 并追加下线时间、替代路径与原因说明。
     */
    @Bean
    @ConditionalOnMissingBean(name = "apiDeprecationOperationCustomizer")
    public OperationCustomizer apiDeprecationOperationCustomizer() {
        return (operation, handlerMethod) -> {
            ApiDeprecation deprecation = AnnotatedElementUtils.findMergedAnnotation(
                    handlerMethod.getMethod(), ApiDeprecation.class);
            if (deprecation == null) {
                deprecation = AnnotatedElementUtils.findMergedAnnotation(
                        handlerMethod.getBeanType(), ApiDeprecation.class);
            }
            boolean javaDeprecated = AnnotatedElementUtils.hasAnnotation(handlerMethod.getMethod(), Deprecated.class)
                    || AnnotatedElementUtils.hasAnnotation(handlerMethod.getBeanType(), Deprecated.class);

            if (deprecation == null && !javaDeprecated) {
                return operation;
            }

            operation.setDeprecated(true);
            StringBuilder notice = new StringBuilder("⚠️ 接口已弃用");
            if (deprecation != null) {
                if (!deprecation.since().isBlank()) {
                    notice.append("（自 ").append(deprecation.since().trim()).append(" 起）");
                }
                if (!deprecation.sunset().isBlank()) {
                    notice.append("，计划下线时间：`").append(deprecation.sunset().trim()).append("`");
                }
                if (!deprecation.replacement().isBlank()) {
                    notice.append("，请迁移至 `").append(deprecation.replacement().trim()).append("`");
                }
                if (!deprecation.reason().isBlank()) {
                    notice.append("。原因：").append(deprecation.reason().trim());
                }
            }
            appendDescription(operation, notice.toString());
            return operation;
        };
    }

    private Map<String, Object> buildAuthExtension(String expression) {
        boolean isPublic = expression.contains("permitAll()");
        boolean platformAdmin = expression.contains("isPlatformAdmin()");
        boolean selfAllowed = expression.contains("authentication.principal.id");
        List<String> roles = extractRoles(expression);

        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("public", isPublic);
        meta.put("authenticated", !isPublic);
        meta.put("roles", roles);
        meta.put("platformAdmin", platformAdmin);
        meta.put("selfAllowed", selfAllowed);
        meta.put("expression", expression);
        return meta;
    }

    private void ensureDefaultAuthExtension(Operation operation, HandlerMethod handlerMethod) {
        if (operation.getExtensions() != null && operation.getExtensions().containsKey(EXT_AUTH)) {
            return;
        }
        boolean isPublic = (operation.getSecurity() != null && operation.getSecurity().isEmpty())
                || hasEmptySecurityRequirements(handlerMethod);
        if (isPublic) {
            operation.setSecurity(List.of());
            appendDescription(operation, "🔓 公开接口，无需认证");
        }
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("public", isPublic);
        meta.put("authenticated", !isPublic);
        meta.put("roles", List.of());
        meta.put("platformAdmin", false);
        meta.put("selfAllowed", false);
        operation.addExtension(EXT_AUTH, meta);
    }

    private boolean hasEmptySecurityRequirements(HandlerMethod handlerMethod) {
        SecurityRequirements methodReqs = AnnotatedElementUtils.findMergedAnnotation(
                handlerMethod.getMethod(), SecurityRequirements.class);
        if (methodReqs != null) {
            return methodReqs.value().length == 0;
        }
        SecurityRequirements classReqs = AnnotatedElementUtils.findMergedAnnotation(
                handlerMethod.getBeanType(), SecurityRequirements.class);
        return classReqs != null && classReqs.value().length == 0;
    }

    private void attachIdempotencyExtension(Operation operation, HandlerMethod handlerMethod) {
        Method method = handlerMethod.getMethod();
        for (Annotation annotation : method.getAnnotations()) {
            if (IDEMPOTENT_ANNOTATION_NAME.equals(annotation.annotationType().getName())) {
                Map<String, Object> meta = new LinkedHashMap<>();
                meta.put("required", true);
                meta.put("mode", readAnnotationProperty(annotation, "mode", "TOKEN"));
                meta.put("header", readAnnotationProperty(annotation, "tokenHeader", "X-Idempotency-Token"));
                String keyExpr = readAnnotationProperty(annotation, "key", "");
                if (!keyExpr.isBlank()) {
                    meta.put("key", keyExpr);
                }
                operation.addExtension(EXT_IDEMPOTENT, meta);
                return;
            }
        }

        for (Parameter parameter : method.getParameters()) {
            RequestHeader header = AnnotatedElementUtils.findMergedAnnotation(parameter, RequestHeader.class);
            if (header == null) {
                continue;
            }
            String headerName = !header.name().isBlank() ? header.name() : header.value();
            if ("Idempotency-Key".equalsIgnoreCase(headerName)
                    || "X-Idempotency-Token".equalsIgnoreCase(headerName)) {
                Map<String, Object> meta = new LinkedHashMap<>();
                meta.put("required", header.required());
                meta.put("mode", "HEADER");
                meta.put("header", headerName);
                operation.addExtension(EXT_IDEMPOTENT, meta);
                return;
            }
        }
    }

    private void attachPaginationExtension(Operation operation, HandlerMethod handlerMethod) {
        Method method = handlerMethod.getMethod();
        boolean paginated = false;
        String returnTypeName = method.getReturnType().getSimpleName();
        if ("Page".equals(returnTypeName) || "StablePage".equals(returnTypeName)) {
            paginated = true;
        }
        if (!paginated) {
            for (Parameter parameter : method.getParameters()) {
                if ("org.springframework.data.domain.Pageable".equals(parameter.getType().getName())) {
                    paginated = true;
                    break;
                }
            }
        }
        if (paginated) {
            Map<String, Object> meta = new LinkedHashMap<>();
            meta.put("style", "spring-page");
            meta.put("zeroBased", true);
            operation.addExtension(EXT_PAGINATION, meta);
        }
    }

    private void attachErrorHintsExtension(Operation operation) {
        if (operation.getResponses() == null || operation.getResponses().isEmpty()) {
            return;
        }
        List<Map<String, Object>> hints = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (var entry : operation.getResponses().entrySet()) {
            String status = entry.getKey();
            ApiResponse response = entry.getValue();
            if (response == null || response.getDescription() == null || response.getDescription().isBlank()) {
                continue;
            }
            Matcher matcher = ERROR_HINT_PATTERN.matcher(response.getDescription());
            while (matcher.find()) {
                String name = matcher.group(1);
                int code = Integer.parseInt(matcher.group(2));
                String dedupKey = status + ":" + code;
                if (seen.add(dedupKey)) {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("status", status);
                    item.put("code", code);
                    item.put("name", name);
                    hints.add(item);
                }
            }
        }
        if (!hints.isEmpty()) {
            hints.sort(Comparator.comparingInt((Map<String, Object> m) -> {
                        Object rawCode = m.get("code");
                        return rawCode instanceof Integer num ? num : 0;
                    })
                    .thenComparing(m -> String.valueOf(m.get("status"))));
            operation.addExtension(EXT_ERRORS, hints);
        }
    }

    private void attachRiskExtension(Operation operation, HandlerMethod handlerMethod) {
        Method method = handlerMethod.getMethod();
        String risk = resolveRiskLevel(method);
        if (risk != null) {
            operation.addExtension(EXT_RISK, risk);
        }
    }

    private @Nullable String resolveRiskLevel(Method method) {
        if (AnnotatedElementUtils.hasAnnotation(method, DeleteMapping.class)) {
            return "destructive";
        }
        if (AnnotatedElementUtils.hasAnnotation(method, GetMapping.class)) {
            return "read";
        }
        if (AnnotatedElementUtils.hasAnnotation(method, PostMapping.class)
                || AnnotatedElementUtils.hasAnnotation(method, PutMapping.class)
                || AnnotatedElementUtils.hasAnnotation(method, PatchMapping.class)) {
            return "write";
        }
        RequestMapping mapping = AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping.class);
        if (mapping != null && mapping.method().length > 0) {
            RequestMethod first = mapping.method()[0];
            if (first == RequestMethod.DELETE) {
                return "destructive";
            }
            if (first == RequestMethod.GET || first == RequestMethod.HEAD || first == RequestMethod.OPTIONS) {
                return "read";
            }
            return "write";
        }
        return null;
    }

    private String readAnnotationProperty(Annotation annotation, String propertyName, String fallback) {
        try {
            Method accessor = annotation.annotationType().getMethod(propertyName);
            Object val = accessor.invoke(annotation);
            return val != null ? val.toString() : fallback;
        } catch (ReflectiveOperationException ignored) {
            return fallback;
        }
    }

    private List<String> extractRoles(String expression) {
        Set<String> roles = new LinkedHashSet<>();
        Matcher roleMatcher = HAS_ROLE_PATTERN.matcher(expression);
        while (roleMatcher.find()) {
            roles.add(roleMatcher.group(1));
        }
        Matcher anyRoleMatcher = HAS_ANY_ROLE_PATTERN.matcher(expression);
        while (anyRoleMatcher.find()) {
            Matcher tokenMatcher = QUOTED_TOKEN_PATTERN.matcher(anyRoleMatcher.group(1));
            while (tokenMatcher.find()) {
                roles.add(tokenMatcher.group(1));
            }
        }
        return new ArrayList<>(roles);
    }

    private String stripNumericSuffix(String operationId) {
        Matcher matcher = NUMERIC_SUFFIX_PATTERN.matcher(operationId);
        return matcher.matches() ? matcher.group(1) : operationId;
    }

    private String buildDeterministicOperationId(PathItem.HttpMethod method, String path, String baseId) {
        String[] rawSegments = path.split("/");
        StringBuilder suffix = new StringBuilder();
        for (String segment : rawSegments) {
            if (segment.isBlank()) {
                continue;
            }
            String cleaned = segment.startsWith("{") && segment.endsWith("}")
                    ? "By" + toPascalCase(segment.substring(1, segment.length() - 1))
                    : toPascalCase(segment);
            suffix.append(cleaned);
        }
        if (suffix.isEmpty()) {
            return baseId + toPascalCase(method.name().toLowerCase(Locale.ROOT));
        }
        return baseId + suffix;
    }

    private String toPascalCase(String raw) {
        String[] parts = raw.split("[^A-Za-z0-9]+");
        StringBuilder sb = new StringBuilder();
        for (String part : parts) {
            if (part.isEmpty()) {
                continue;
            }
            sb.append(Character.toUpperCase(part.charAt(0)));
            if (part.length() > 1) {
                sb.append(part.substring(1));
            }
        }
        return sb.toString();
    }

    private SecurityScheme bearerScheme() {
        return new SecurityScheme()
                .type(SecurityScheme.Type.HTTP)
                .scheme("bearer")
                .bearerFormat("JWT")
                .description("""
                        直接输入 JWT Access Token。
                        
                        获取方式：
                        1. 用户名密码：通过 OAuth2 授权码流程获取
                        2. 短信验证码：POST /oauth2/token (grant_type=sms_code&phone=xxx&code=xxx&client_id=eagleWeb)
                        3. 微信登录：通过微信扫码/小程序流程获取""");
    }

    private SecurityScheme oauth2Scheme() {
        // 直连调试时需要绝对 URL；通过网关聚合 Swagger 时相对路径即可。
        String base = properties.getAuthServerUrl() == null ? "" : properties.getAuthServerUrl();
        String authorizationUrl = base.isBlank()
                ? SecurityConstants.AUTH_AUTHORIZE
                : base + SecurityConstants.AUTH_AUTHORIZE;
        String tokenUrl = base.isBlank()
                ? SecurityConstants.AUTH_TOKEN
                : base + SecurityConstants.AUTH_TOKEN;

        return new SecurityScheme()
                .type(SecurityScheme.Type.OAUTH2)
                .description("OAuth2 授权码流程（PKCE），适用于用户名密码登录")
                .flows(new OAuthFlows()
                        .authorizationCode(new OAuthFlow()
                                .authorizationUrl(authorizationUrl)
                                .tokenUrl(tokenUrl)
                                .scopes(new Scopes()
                                        .addString("openid", "OpenID 身份标识")
                                        .addString("profile", "用户基本信息"))));
    }

    private @Nullable String extractRoleDescription(String preAuthorizeValue) {
        List<String> roles = extractRoles(preAuthorizeValue);
        boolean platformAdmin = preAuthorizeValue.contains("isPlatformAdmin()");

        if (preAuthorizeValue.contains("isAuthenticated()")) {
            if (!roles.isEmpty()) {
                StringBuilder sb = new StringBuilder("需要角色 ");
                for (String role : roles) {
                    sb.append("`").append(role).append("` ");
                }
                sb.append("或已登录用户");
                return sb.toString();
            }
            return "需要登录";
        }

        if (platformAdmin) {
            if (preAuthorizeValue.contains("authentication.principal.id")) {
                return "需要平台管理员权限或本人操作";
            }
            return "需要平台管理员权限";
        }

        if (!roles.isEmpty()) {
            if (preAuthorizeValue.contains("authentication.principal.id")) {
                return "需要角色 `" + roles.getFirst() + "` 或本人操作";
            }
            StringBuilder sb = new StringBuilder("需要角色 `").append(roles.getFirst()).append("`");
            for (int i = 1; i < roles.size(); i++) {
                sb.append(" / `").append(roles.get(i)).append("`");
            }
            return sb.toString();
        }

        if (preAuthorizeValue.contains("authentication.principal.id")) {
            return "仅限本人操作";
        }

        return null;
    }

    private void appendDescription(io.swagger.v3.oas.models.Operation operation, String text) {
        String existing = operation.getDescription();
        if (existing != null && !existing.isBlank()) {
            operation.setDescription(existing + "<br/>" + text);
        } else {
            operation.setDescription(text);
        }
    }

    private String apiDescription() {
        return properties.getDescription() != null ? properties.getDescription() : """
                Eagle 企业级应用接口文档
                
                ## 认证方式
                
                ### 方式一：Bearer Token（推荐调试用）
                点击右上角 **Authorize** 按钮，在 BearerAuth 中粘贴 JWT Token。
                
                ### 方式二：OAuth2 授权码流程
                点击 **Authorize** 按钮，在 OAuth2 中点击授权，跳转登录页完成认证。
                
                ### 方式三：短信验证码获取 Token
                1. 调用 `POST /sms/code?phone=手机号` 获取验证码
                2. 调用 `POST /oauth2/token` 参数：
                   - `grant_type=sms_code`
                   - `phone=手机号`
                   - `code=验证码`
                   - `client_id=eagleWeb`
                3. 复制返回的 `access_token`，粘贴到 BearerAuth 中
                
                ## 角色说明
                
                | 角色 | 说明 |
                |------|------|
                | `admin` | 系统管理员，拥有所有管理权限 |
                | `user` | 普通用户，拥有基础查看权限 |
                """;
    }
}
