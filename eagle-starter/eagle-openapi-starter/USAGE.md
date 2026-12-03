# eagle-openapi-starter — Swagger / OpenAPI 3.0（SpringDoc）

## 何时使用

- 对外提供 REST API 的服务
- Swagger UI 调试 / Apifox 同步 / OpenAPI Generator

## 何时不要使用

- 纯内部 RPC（已有 `RestClient` / `@HttpExchange` 内部契约）
- 网关本身仅做文档聚合，不暴露业务 API

## 依赖与启用

`eagle-openapi-starter` 只提供通用 OpenAPI Bean、JWT Security Scheme 和
`@PreAuthorize` 文档增强。应用统一基于 Servlet / Spring MVC：

```gradle
dependencies {
    implementation project(':eagle-starter:eagle-openapi-starter')
    implementation 'org.springframework.boot:spring-boot-starter-webmvc'
    implementation 'org.springdoc:springdoc-openapi-starter-webmvc-ui'
}
```

```yaml
eagle.openapi:
  title: 订单服务 API
  version: v1.0.0
  description: 订单创建、查询、取消
  auth-server-url: http://localhost:8080      # OAuth2 流程显示

# 生产关闭 Swagger UI / api-docs
springdoc:
  swagger-ui:
    enabled: true
  api-docs:
    enabled: true
```

`EagleOpenApiAutoConfiguration` 自动注入 `OpenAPI` Bean（默认设置 `servers: [{url: "/"}]` 适配网关聚合，并注册 `BearerAuth`（HTTP Bearer JWT）与 `OAuth2`（授权码 + PKCE，`openid` / `profile`）两套 SecurityScheme）、`preAuthorizeOperationCustomizer`（根据 `@PreAuthorize` 自动在接口描述中追加 `🔓 公开接口，无需认证` 或 `🔒 ...` 权限要求）、`internalPathFilteringOpenApiCustomizer`（默认剔除 `/internal/**` 内部接口）以及 `apiDeprecationOperationCustomizer`（解析 `@ApiDeprecation` / `@Deprecated` 标记接口弃用状态并追加迁移提示），业务方只需使用 SpringDoc 与 `@ApiDeprecation` 注解。

## 核心注解（来自 SpringDoc）

| 注解                                            | 用途                    |
|-----------------------------------------------|-----------------------|
| `@Tag(name, description)`                     | Controller 类级 — 资源域分组 |
| `@Operation(summary, description, responses)` | 方法级 — 接口说明            |
| `@ApiResponses` / `@ApiResponse`              | 响应码说明                 |
| `@Schema(description, example, requiredMode)` | DTO 字段说明              |
| `@Parameter(description)`                     | 单参数说明                 |

## 最小示例

```java

@Tag(name = "订单管理", description = "订单 CRUD")
@RestController
@RequestMapping("/api/v1/orders")
@RequiredArgsConstructor
public class OrderController {

    @Operation(summary = "创建订单",
            responses = {
                    @ApiResponse(responseCode = "201", description = "创建成功"),
                    @ApiResponse(responseCode = "400", description = "参数错误"),
                    @ApiResponse(responseCode = "409", description = "重复订单号")
            })
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public OrderResponse create(@Valid @RequestBody CreateOrderRequest req) {
        return orderService.create(req);
    }

    @ApiDeprecation(since = "1.2.0", sunset = "2026-07-01", replacement = "/api/v2/orders", reason = "旧版兼容入口")
    @Operation(summary = "历史创建接口（已弃用）")
    @PostMapping("/legacy")
    public OrderResponse legacyCreate(@Valid @RequestBody CreateOrderRequest req) {
        return orderService.create(req);
    }
}

@Schema(description = "创建订单请求")
public record CreateOrderRequest(
        @Schema(description = "商品 ID 列表", requiredMode = REQUIRED, example = "[101, 102]")
        @NotEmpty List<Long> productIds,

        @Schema(description = "收货地址 ID", requiredMode = REQUIRED, example = "9527")
        @NotNull Long addressId,

        @Schema(description = "备注", maxLength = 200, example = "请尽快发货")
        @Size(max = 200) String remark
) {
}

@Schema(description = "订单详情")
public record OrderResponse(
        @Schema(description = "订单 ID", example = "10086") Long id,
        @Schema(description = "订单号", example = "ORD20260430123456") String orderNo,
        @Schema(description = "金额", example = "199.00") BigDecimal totalAmount
) {
}
```

访问：`http://localhost:port/swagger-ui.html`、`http://localhost:port/v3/api-docs`

## 配置项

| key | 类型 | 默认 | 说明 |
|---|---|---|---|
| `eagle.openapi.title` | String | `Eagle API` | 文档标题 |
| `eagle.openapi.version` | String | `v1.0.0` | 版本 |
| `eagle.openapi.description` | String | `null`（回退内置 Markdown 说明） | 描述；未配置时使用包含认证说明与角色表的内置文本 |
| `eagle.openapi.auth-server-url` | String | `""` | OAuth2 授权服务器基地址；留空时使用相对路径 `/oauth2/authorize` 与 `/oauth2/token`（适配网关聚合） |
| `eagle.openapi.exclude-internal-paths` | boolean | `true` | 是否自动从 OpenAPI 文档剔除 `/internal/**` 内部接口 |

⚠️ **starter 仅 5 个字段**，没有 `enabled` / `groups` 等。

## 生产关闭文档暴露

```yaml
# application-prod.yml
springdoc:
  api-docs:
    enabled: false
  swagger-ui:
    enabled: false
```

## 接口分组（用 SpringDoc 原生 GroupedOpenApi）

```java

@Configuration
public class OpenApiGroupConfig {

    @Bean
    public GroupedOpenApi adminApi() {
        return GroupedOpenApi.builder()
                .group("admin")
                .pathsToMatch("/api/admin/**")
                .build();
    }

    @Bean
    public GroupedOpenApi publicApi() {
        return GroupedOpenApi.builder()
                .group("public")
                .pathsToMatch("/api/v1/**")
                .build();
    }
}
```

## 常见错误

- ❌ 生产暴露 `/v3/api-docs` → ✅ `springdoc.api-docs.enabled: false`
- ❌ `@Schema(example = "<密码>")` → ✅ 敏感字段不放 example
- ❌ 直接把 JPA 实体当响应 → ✅ 必须用 Response DTO
- ❌ `@Schema(requiredMode = REQUIRED)` 但 `@NotNull` 缺失 → ✅ 两者必须配套
- ❌ Controller 无 `@Tag` → ✅ 类级必须有
- ❌ 配置写 `eagle.openapi.servers/groups` → ✅ 没有这些字段

## 关联规则

- `.agents/rules/03-api-error.md`
- `.agents/rules/05-security.md` — 生产关闭文档
