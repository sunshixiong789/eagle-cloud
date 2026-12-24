# eagle-openapi-starter — Swagger / OpenAPI 3.0（SpringDoc）

## 何时使用

- 对外提供 REST API 的服务
- Swagger UI 调试 / Apifox 同步 / OpenAPI Generator

## 何时不要使用

- 纯内部 RPC（已有 `RestClient` / `@HttpExchange` 内部契约）
- 网关仅做文档聚合，不暴露业务 API

## 依赖与启用

`eagle-openapi-starter` 只提供通用 OpenAPI Bean、JWT Security Scheme 和
`@PreAuthorize` 文档增强。应用统一基于 Servlet / Spring MVC：

```gradle
dependencies {
    implementation 'com.eagle:eagle-openapi-starter'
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

`EagleOpenApiAutoConfiguration` 自动注入 `OpenAPI` Bean、JWT Security Scheme，业务方只需用 SpringDoc 注解。

## 核心注解（来自 SpringDoc）

| 注解                                            | 用途                    |
|-----------------------------------------------|-----------------------|
| `@Tag(name, description)`                     | Controller 类级 — 资源域分组 |
| `@Operation(summary, description, responses)` | 方法级 — 接口说明            |
| `@ApiResponses` / `@ApiResponse`              | 响应码与业务错误码提示（描述中写 `ERROR_NAME(12345)` 自动提取至 `x-eagle-errors`） |
| `@SecurityRequirements`                       | 空注解标注公开匿名端点（自动输出 `security: []` 与 `x-eagle-auth.public = true`，替代禁用的 `@PreAuthorize("permitAll()")`） |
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
                    @ApiResponse(responseCode = "400", description = "INVALID_PARAMETER(400)"),
                    @ApiResponse(responseCode = "409", description = "ORDER_ALREADY_EXISTS(50001)")
            })
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public OrderResponse create(@Valid @RequestBody CreateOrderRequest req) {
        return orderService.create(req);
    }

    @Operation(summary = "分页查询订单")
    @GetMapping
    public Page<OrderResponse> query(@ParameterObject
                                     @Parameter(description = "分页参数（page 从 0 开始）")
                                     @PageableDefault Pageable pageable) {
        return orderService.findAll(pageable);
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

| key                             | 类型     | 默认                    | 说明                                    |
|---------------------------------|--------|-----------------------|---------------------------------------|
| `eagle.openapi.title`           | String | `Eagle API`           | 文档标题                                  |
| `eagle.openapi.version`         | String | `v1.0.0`              | 版本                                    |
| `eagle.openapi.description`     | String | —                     | 描述                                    |
| `eagle.openapi.auth-server-url` | String | `""` | OAuth2 授权服务器地址（authorizeUrl/tokenUrl） |
| `eagle.openapi.exclude-internal-paths` | boolean | `true` | 是否自动剔除 `/internal/**` 内部服务路径 |

⚠️ **starter 仅 5 个字段**，没有 `enabled` / `groups` 等；网关 `eagle-gateway-service` 通过 Consul metadata `spring-doc`（或本地 `static-targets`）聚合各微服务文档。

## 接口版本与弃用标注（`@ApiDeprecation`）

对准备下线的老版本端点或控制器标记 `@ApiDeprecation(since, sunset, replacement, reason)`：
- 运行时由 `eagle-common-starter` 的 `ApiDeprecationInterceptor` 自动返回 `Deprecation: true`、`Sunset` 与 `Link: <replacement>; rel="successor-version"` 响应头；
- 文档层由 `apiDeprecationOperationCustomizer` 自动将 OpenAPI 操作标为 `deprecated: true` 并追加迁移提示。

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
- ❌ 公开端点写 `@PreAuthorize("permitAll()")` → ✅ 放行配在 `permit-paths` / `SecurityFilterChain`，文档标注空 `@SecurityRequirements`
- ❌ 类级 `@PreAuthorize` 无需在方法上重复写 → ✅ `preAuthorizeOperationCustomizer` 自动继承类级 `@PreAuthorize` 并支持方法级覆盖
- ❌ 配置写 `eagle.openapi.servers/groups` → ✅ 没有这些字段

## 关联参考

- `references/conventions.md` — 底座通用规范、DDD 分层、工程门禁与高频踩坑速查
