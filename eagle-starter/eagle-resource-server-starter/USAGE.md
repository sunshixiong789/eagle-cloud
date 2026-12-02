# eagle-resource-server-starter — OAuth2 资源服务器（JWT 鉴权 + EagleUser 注入）

## 何时使用

- 业务服务接收 JWT 鉴权（不签发 Token）
- 需要 `EagleUser` 作为 Spring Security `Authentication.principal`
- 与 `eagle-auth-service`（Authorization Server）配合

## 何时不要使用

- Authorization Server（使用 OAuth2 Authorization Server，如 `eagle-auth-service`）
- 仅调用外部开放 API 且不对外提供受保护接口的服务（无需配置资源服务器）

> 纯内部服务间 HTTP 调用在被调端通过 `InternalServiceSecurity` 校验 OAuth2 `client_credentials` 服务令牌（`token_use=service`），不再依赖 mTLS / API Key；默认 Servlet 用户链会自动拒绝对 `/internal/**` 的外部用户请求。

## 依赖与启用

```gradle
implementation project(':eagle-starter:eagle-resource-server-starter')
```

Choose the web stack in the application module:

```gradle
// Servlet / Spring MVC application
implementation 'org.springframework.boot:spring-boot-starter-webmvc'

// Reactive / WebFlux application
implementation 'org.springframework.boot:spring-boot-starter-webflux'
```

OpenAPI UI is also web-stack specific. Use `eagle-openapi-starter` for shared
OpenAPI customizations, and add the matching SpringDoc UI artifact for the
selected web stack.

> ⚠️ **必填**:引入本 starter 后,`spring.security.oauth2.resourceserver.jwt.issuer-uri`
> 或 `jwk-set-uri` 必须配其一,否则 Spring 找不到 `JwtDecoder`,启动失败。
> `issuer-uri` 启动时立即拉 `/.well-known/openid-configuration`(auth-server 必须可达);
> `jwk-set-uri` 懒加载,本地联调更友好。**值必须是完整 URL(带 `http://` / `https://`)**,
> 裸 `host:port` 启动会失败。

```yaml
# JWT 解码走 Spring Boot 标准配置 —— issuer-uri 与 jwk-set-uri 二选一，必填（推荐 jwk-set-uri 懒加载）
spring.security.oauth2.resourceserver.jwt:
  jwk-set-uri: ${OAUTH2_JWK_SET_URI:http://eagle-auth-service:9090/oauth2/jwks}

# starter 自身配置
eagle.resource-server:
  permit-paths:                   # 额外放行（合并默认白名单）
    - /sms/code
    - /auth/refresh
  token-blacklist:                # 当类路径存在 StringRedisTemplate 时启用 JWT 撤销校验
    key-prefix: "token:blacklist:"
    fail-open: true               # Redis 不可用时是否放行

# OpenAPI / Swagger 配置已迁移到 eagle-openapi-starter（同时支持 Servlet 与 WebFlux）
eagle.openapi:
  title: 订单服务 API
  version: v1.0.0
  description: ""
  auth-server-url: http://localhost:8080   # Swagger OAuth2 流程显示用，可空
```

> ⚠️ **Servlet vs WebFlux 路径匹配差异**：
> - Servlet 链路使用 Spring MVC `Ant` 语法（`*` / `**` / `?`）
> - WebFlux 链路使用 Spring `PathPattern`（`*` / `**` / `{var}` / `{var:regex}`）
> - 简单通配（`/x/**`、`/x/*`）与常见单字符匹配在两种语法下可用，但 `{var:regex}` 等高级正则仅 `PathPattern` 支持；共享配置时建议只用基础通配符。

引入 starter 即通过 Spring Boot `AutoConfiguration.imports` 自动生效，无需额外注解：

```java

@SpringBootApplication
public class OrderServerApplication {
}
```

**默认放行**（无需配置，共 8 条）：`/public/**`、`/actuator/health`、`/actuator/info`、`/swagger-ui/**`、`/swagger-ui.html`、`/swagger-resources/**`、`/v3/api-docs/**`、`/webjars/**`。

## 核心 API

| 类 / 接口 | 说明 |
|---|---|
| `EagleAuthentication` | 自定义 `Authentication`，`getPrincipal()` 返回 `EagleUser` |
| `EagleJwtAuthenticationConverter` | JWT → `EagleAuthentication` 转换器；调用 `requireUserToken(Jwt)` 拒绝 `token_use=service` 令牌进入用户链 |
| `SecurityUtils` | 静态：`getAuthentication() / getCurrentUser() / getCurrentUserId() / getCurrentUsername() / hasRole(role) / hasAnyRole(roles...)`（服务令牌下 `getCurrentUser()` 返回 `null`） |
| `ResourceServerSecurityConfig` | Servlet 默认 `SecurityFilterChain`（显式拒绝 `/internal/**` 并要求 `anyRequest().authenticated()`）；提供静态方法 `userSecurityFilterChain(HttpSecurity, EagleJwtAuthenticationConverter)` 供自定义链时复用 |
| `ReactiveResourceServerSecurityConfig` | WebFlux 默认 `SecurityWebFilterChain` |
| `InternalServiceSecurity` | 提供 `configure(HttpSecurity, JwtDecoder, issuer, audience, clientId)` 构建 `/internal/**` 内部服务鉴权链（校验 `iss` / `exp` / `aud` / `sub == clientId` / `token_use == "service"`） |
| `TokenBlacklistAutoConfiguration` / `BlacklistCheckingJwtDecoder` / `RevocationAwareJwtDecoder` | 当类路径存在 `StringRedisTemplate` 时，自动包装 Boot 标准 `JwtDecoder` Bean 校验 Redis 撤销黑名单 |

## 最小示例

```java

@SpringBootApplication
public class OrderServerApplication {
}

@Tag(name = "订单管理")
@RestController
@RequestMapping("/api/v1/orders")
@RequiredArgsConstructor
public class OrderController {

    private final OrderService orderService;

    @Operation(summary = "我的订单")
    @GetMapping("/me")
    public List<OrderResponse> mine() {
        EagleUser user = SecurityUtils.getCurrentUser();
        return orderService.findByUserId(user.getId());
    }

    @GetMapping("/profile")
    public UserProfileResponse profile(@AuthenticationPrincipal EagleUser principal) {
        return userProfileService.findByUserId(principal.getId());
    }

    @PreAuthorize("hasRole('ADMIN')")
    @GetMapping("/admin/all")
    public Page<OrderResponse> adminAll(@ParameterObject Pageable pageable) {
        return orderService.findAll(pageable);
    }

    @PreAuthorize("hasAnyRole('ADMIN', 'MANAGER')")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public OrderResponse create(@Valid @RequestBody CreateOrderRequest req) {
        return orderService.create(req);
    }
}

// 编程式
if (!SecurityUtils.hasRole("ADMIN")) {
    throw CommonErrorCode.ACCESS_DENIED.toForbiddenException();
}

EagleUser user = SecurityUtils.getCurrentUser();
Long userId = user.getId();
String name = user.getName();
```

> 当前用户信息统一从 `SecurityUtils.getCurrentUser()` 获取；只需要用户 ID 时可用
> `SecurityUtils.getCurrentUserId()`。Controller 参数注入时使用
> `@AuthenticationPrincipal EagleUser principal`。不要用 `@AuthenticationPrincipal Jwt jwt`
> 读取 `subject` / claims 作为业务用户信息，因为 starter 的 principal 是 `EagleUser`。

## 自定义 SecurityFilterChain（含内部服务链）

⚠️ 默认 `ResourceServerSecurityConfig.resourceServerSecurityFilterChain` 带有 `@ConditionalOnMissingBean(SecurityFilterChain.class)`。一旦业务服务自己声明了任意 `SecurityFilterChain` Bean，**默认用户链就会被整体跳过**——因此必须同时通过 `ResourceServerSecurityConfig.userSecurityFilterChain(http, converter)` 显式注册回用户链（或自行完整配置 `.oauth2ResourceServer(...jwtAuthenticationConverter(converter))`）：

```java
@Configuration
public class CustomSecurityConfig {

    @Bean
    @Order(1)
    public SecurityFilterChain internalChain(HttpSecurity http, JwtDecoder jwtDecoder) throws Exception {
        return InternalServiceSecurity
                .configure(http, jwtDecoder, "http://eagle-auth-service:9090", "order-service", "auth-client")
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/internal/**").hasAuthority("SCOPE_internal.read")
                        .anyRequest().denyAll())
                .build();
    }

    @Bean
    @Order(2)
    public SecurityFilterChain userChain(HttpSecurity http,
                                         EagleJwtAuthenticationConverter converter,
                                         ResourceServerSecurityConfig securityConfig) throws Exception {
        return securityConfig.userSecurityFilterChain(http, converter);
    }
}
```

## 配置项

| key | 类型 | 默认 | 说明 |
|---|---|---|---|
| `eagle.resource-server.permit-paths` | List | `[]` | 额外放行路径（合并默认白名单，Servlet=Ant / WebFlux=PathPattern） |
| `eagle.resource-server.token-blacklist.key-prefix` | String | `token:blacklist:` | Redis 撤销黑名单 Key 前缀，需与授权服务器撤销写入一致 |
| `eagle.resource-server.token-blacklist.fail-open` | boolean | `true` | Redis 不可用时是否放行 |

OpenAPI 相关配置移至 `eagle.openapi.*`（详见 `eagle-openapi-starter`）。

JWT 解码走 `spring.security.oauth2.resourceserver.jwt.issuer-uri` 或 `jwk-set-uri`。

## 常见错误

- ❌ 引入 starter 却**没配 issuer-uri / jwk-set-uri** → ✅ 必须二选一，否则启动失败（找不到 `JwtDecoder`）
- ❌ `issuer-uri: 172.27.0.155:9090`（裸 host:port）→ ✅ 必须带 scheme：`http://172.27.0.155:9090`
- ❌ 新增公开接口使用 `@PreAuthorize("permitAll()")` → ✅ 公开路径必须写入 `eagle.resource-server.permit-paths`
- ❌ 声明自定义 `SecurityFilterChain` 却忘了保留用户链或遗漏 `EagleJwtAuthenticationConverter` → ✅ 必须同时注册 `userSecurityFilterChain(http, converter)`
- ❌ 自己 `request.getHeader("Authorization")` 解析 → ✅ `SecurityUtils.getCurrentUser()`
- ❌ `@AuthenticationPrincipal Jwt jwt` 取当前用户 → ✅ `SecurityUtils.getCurrentUser()` 或 `@AuthenticationPrincipal EagleUser principal`
- ❌ Token 放 URL → ✅ 仅 `Authorization: Bearer xxx`
- ❌ RestClient 调用不透传 Token → ✅ 引入 `eagle-restclient-starter`
- ❌ 配置写 `eagle.security.oauth2.resource-server.*` → ✅ 真实是 **`eagle.resource-server.*`**
- ❌ 配置写 `public-paths` → ✅ 真实是 **`permit-paths`**
- ❌ 配置写 `enable-swagger` → ✅ 没有此字段，Swagger 默认放行

## 关联规则

- `.agents/rules/05-security.md`
- `.agents/rules/03-api-error.md`
