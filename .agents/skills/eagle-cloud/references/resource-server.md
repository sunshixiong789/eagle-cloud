---
name: eagle-resource-server
description: Use when implementing OAuth2 resource server (JWT-protected service) in eagle-cloud projects — EagleAuthentication, SecurityUtils, InternalServiceSecurity (/internal/** service-to-service JWT), token blacklist revocation check, @PreAuthorize, EagleUser principal
---

# eagle-resource-server-starter — OAuth2 资源服务器（JWT 鉴权 + 内部服务校验 + EagleUser）

## 何时使用

- 业务服务接收 JWT 鉴权（不签发 Token）
- 需要 `EagleUser` 作为 Spring Security `Authentication.principal`
- 需要对 `/internal/**` 服务间内部端点校验 OAuth2 `client_credentials` 服务凭证（`InternalServiceSecurity`）
- 需要配合 `token:blacklist:{jti}` 与 `BlacklistCheckingJwtDecoder` / `RevocationAwareJwtDecoder` 做令牌撤销校验

## 何时不要使用

- Authorization Server 本身（`eagle-auth-service` 直接使用 Spring Authorization Server）
- 网关路由聚合层（`eagle-gateway-service` 基于 Gateway WebMVC 做路由转发与边界过滤，不启用资源服务器）

## 依赖与启用

```gradle
implementation project(':eagle-starter:eagle-resource-server-starter')
implementation 'org.springframework.boot:spring-boot-starter-webmvc'
```

OpenAPI UI 由 `eagle-openapi-starter` + `org.springdoc:springdoc-openapi-starter-webmvc-ui` 提供。

> ⚠️ **必填**：引入本 starter 后，`spring.security.oauth2.resourceserver.jwt.issuer-uri` 或 `jwk-set-uri` 必须配其一，否则启动失败（找不到 `JwtDecoder`）。
> `issuer-uri` 启动时立即拉取 `/.well-known/openid-configuration`（auth-server 必须可达）；`jwk-set-uri` 懒加载。**值必须是完整 URL（带 `http://` / `https://`）**，裸 `host:port` 启动会失败。

```yaml
# JWT 解码走 Spring Boot 标准配置 —— issuer-uri 与 jwk-set-uri 二选一，必填
spring.security.oauth2.resourceserver.jwt:
  issuer-uri: ${OAUTH2_ISSUER:http://eagle-auth-service:8081}

# starter 自身配置
eagle.resource-server:
  permit-paths:                   # 额外放行（合并默认白名单）
    - /sms/code
    - /auth/refresh
  token-blacklist:
    key-prefix: "token:blacklist:"
    fail-open: true               # Redis 故障时是否降级放行（默认 true）
```

引入 starter 即通过 `AutoConfiguration.imports` 中的 `ResourceServerAutoConfiguration` 与 `TokenBlacklistAutoConfiguration` 自动生效，无需额外启用注解。

**默认放行**（无需配置）：`/public/**`、`/actuator/health`、`/actuator/info`、`/swagger-ui/**`、`/v3/api-docs/**` 等。**默认要求认证**：`anyRequest().authenticated()` 已在 filter chain 中强制生效。

## 核心 API

| 类 / 组件 | 说明 |
|---|---|
| `EagleAuthentication` | 自定义 `Authentication`，`getPrincipal()` 返回 `EagleUser` |
| `EagleJwtAuthenticationConverter` | JWT → `EagleAuthentication` 转换器（自定义 `SecurityFilterChain` 必须显式挂载） |
| `SecurityUtils` | 静态：`getAuthentication()` / `getCurrentUser()` / `getCurrentUserId()` / `getCurrentUsername()` / `hasRole(role)` / `hasAnyRole(roles...)` |
| `ResourceServerSecurityConfig` | Servlet 默认 `SecurityFilterChain`（业务可定义更高优先级 `@Order` Bean 扩展或覆盖） |
| `InternalServiceSecurity` | `/internal/**` 专用安全链配置器：校验 issuer、exp、audience、subject(`clientId`) 与 `token_use=service` |
| `RevocationAwareJwtDecoder` | 支持令牌撤销校验的 `JwtDecoder` 装饰抽象 |
| `BlacklistCheckingJwtDecoder` | 基于 Redis `token:blacklist:{jti}` 检查撤销状态（由 `TokenBlacklistAutoConfiguration` 装配） |
| `ResourceServerProperties` | 绑定 `eagle.resource-server.*`（`permitPaths`、`tokenBlacklist.keyPrefix`、`tokenBlacklist.failOpen`） |

## 最小示例

```java
@Tag(name = "订单管理")
@RestController
@RequestMapping("/api/v1/orders")
@RequiredArgsConstructor
public class OrderController {

    private final OrderService orderService;

    // 默认 filter chain 已要求登录，禁止再写冗余的 @PreAuthorize("isAuthenticated()")
    @Operation(summary = "我的订单")
    @GetMapping("/me")
    public List<OrderResponse> mine(@AuthenticationPrincipal EagleUser principal) {
        return orderService.findByUserId(principal.getId());
    }

    @Operation(summary = "管理员分页查询订单")
    @PreAuthorize("hasRole('admin')")
    @GetMapping("/admin/all")
    public Page<OrderResponse> adminAll(@ParameterObject
                                        @Parameter(description = "分页参数（page 从 0 开始）")
                                        @PageableDefault Pageable pageable) {
        return orderService.findAll(pageable);
    }

    @Operation(summary = "创建订单")
    @PreAuthorize("hasAnyRole('admin', 'operator')")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public OrderResponse create(@Valid @RequestBody CreateOrderRequest req) {
        EagleUser current = SecurityUtils.getCurrentUser();
        return orderService.create(current.getId(), req);
    }
}
```

> 编程式获取当前用户统一使用 `SecurityUtils.getCurrentUser()` 或 `SecurityUtils.getCurrentUserId()`，Controller 参数注入使用 `@AuthenticationPrincipal EagleUser principal`。不要用 `@AuthenticationPrincipal Jwt jwt` 读取业务用户信息；注意服务间机器凭证（`token_use=service`）没有用户身份，`SecurityUtils.getCurrentUser()` 会返回 `null`。

## 自定义 `SecurityFilterChain` 与 `/internal/**` 内部链

1. 自定义业务安全链取代 starter 默认链时，**必须显式接上 `EagleJwtAuthenticationConverter`**，否则 `principal` 不是 `EagleUser`，所有 `hasRole(...)` 会静默全部 403：

```java
@Bean
@Order(2)
SecurityFilterChain apiChain(HttpSecurity http, JwtDecoder jwtDecoder,
                             EagleJwtAuthenticationConverter jwtConverter) throws Exception {
    return http.securityMatcher("/api/**")
            .authorizeHttpRequests(a -> a.anyRequest().authenticated())
            .oauth2ResourceServer(o -> o.jwt(j -> j
                    .decoder(jwtDecoder)
                    .jwtAuthenticationConverter(jwtConverter)))
            .build();
}
```

2. 暴露 `/internal/**` 给下游服务用 OAuth2 `client_credentials` 调用时，在更高优先级的链上使用 `InternalServiceSecurity.configure(...)`：

```java
@Bean
@Order(1)
SecurityFilterChain internalChain(HttpSecurity http, JwtDecoder jwtDecoder) throws Exception {
    return InternalServiceSecurity.configure(http, jwtDecoder, issuerUri, "eagle-system", "eagle-auth-client")
            .authorizeHttpRequests(a -> a
                    .requestMatchers("/internal/authorization/**").hasAuthority("SCOPE_internal.authz.read")
                    .anyRequest().denyAll())
            .build();
}
```

## 配置项

| key | 类型 | 默认 | 说明 |
|---|---|---|---|
| `eagle.resource-server.permit-paths` | List\<String\> | `[]` | 额外放行路径（合并默认白名单，Servlet Ant 匹配语法） |
| `eagle.resource-server.token-blacklist.key-prefix` | String | `"token:blacklist:"` | 撤销令牌 Redis Key 前缀 |
| `eagle.resource-server.token-blacklist.fail-open` | boolean | `true` | 黑名单检查遇到 Redis 异常时是否放行 |

JWT 解码走 `spring.security.oauth2.resourceserver.jwt.issuer-uri` 或 `jwk-set-uri`；OpenAPI 相关配置在 `eagle-openapi-starter`（`eagle.openapi.*`）。

## 常见错误

- ❌ 引入 starter 却**没配 `issuer-uri` / `jwk-set-uri`** → ✅ 必须二选一，否则启动失败（找不到 `JwtDecoder`）
- ❌ `issuer-uri: 172.27.0.155:8081`（裸 `host:port`）→ ✅ 必须带 scheme：`http://172.27.0.155:8081`
- ❌ 写 `@PreAuthorize("isAuthenticated()")` 或 `@PreAuthorize("permitAll()")` → ✅ 已被 `LayeredArchitectureTest` ArchUnit 门禁禁止；公开接口配 `permit-paths`
- ❌ 自定义 `SecurityFilterChain` 忘记挂 `EagleJwtAuthenticationConverter` → ✅ 必须显式配置 `.jwtAuthenticationConverter(jwtConverter)`
- ❌ 自己解析 `request.getHeader("Authorization")` 或 `@AuthenticationPrincipal Jwt` → ✅ `SecurityUtils.getCurrentUser()` / `@AuthenticationPrincipal EagleUser`
- ❌ Token 放 URL → ✅ 仅 `Authorization: Bearer xxx`
- ❌ 配置写 `eagle.security.oauth2.resource-server.*` 或 `public-paths` → ✅ 真实是 `eagle.resource-server.permit-paths`

## 关联规则

- `.agents/rules/05-security.md` — 认证、内部调用与安全边界
- `.agents/rules/03-api-error.md` — 权限声明、OpenAPI 与异常映射
