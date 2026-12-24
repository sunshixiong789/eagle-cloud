# 接口、异常与错误码

## RESTful 约定

- URL 用名词复数、kebab-case：`/users`、`/membership-cards`；嵌套表从属：`/orders/{orderId}/items`
- **URL 中禁止出现动词**（用 HTTP 方法 + 名词资源）
- 管理端收敛到 `/admin/**`；服务间机器接口放 `/internal/**`，第三方 webhook 使用独立路径与签名校验
- 版本走路径 `/api/v1/...`；破坏性变更才开 `/api/v2/`，v1 保留 ≥ 3 个月并标记 `@ApiDeprecation(since, sunset, replacement, reason)`（由 `ApiDeprecationInterceptor` 与 OpenAPI 定制器同步输出 `Deprecation` / `Sunset` / `Link` 响应头与弃用说明）
- 内部同步 HTTP 接口（`/internal/**`）契约样本集中维护在 `docs/contracts/internal/`，双侧必须同步运行 `InternalApiContractTest` 保证 DTO 与路径兼容性；对外 OpenAPI 文档默认剔除 `/internal/**`（`eagle.openapi.exclude-internal-paths=true`）

## 响应格式：不用包装类

**直接返回数据，不用 `ApiResult` 包装**（仓库中确无此类），成功直接返回业务载荷，错误由全局异常处理返回标准错误响应，语义由 HTTP 状态码传递。

- 请求 / 响应 DTO 一律 `record`（见 `01-java25.md`）
- 分页用 Spring Data `Page<T>`，列表查询用投影接口
- 创建成功返 `201`（`@ResponseStatus(HttpStatus.CREATED)`）
- 金额返回原始 `BigDecimal`、日期返回 ISO 8601，由前端按 locale 格式化

## 权限声明

`eagle-resource-server-starter` 的 filter chain 已是 `permitPaths.permitAll() + anyRequest().authenticated()`，**默认就要求登录**。由此：

```java
// ❌ 多余：filter chain 已强制登录（由 ArchUnit 门禁自动拦截）
@PreAuthorize("isAuthenticated()")
@GetMapping("/me")
public UserResponse me() { ... }

// ✅ 直接写
@GetMapping("/me")
public UserResponse me() { ... }
```

```java
// ❌ 无效：不会让接口变公开，路径不在白名单仍 401（由 ArchUnit 门禁自动拦截）
@PreAuthorize("permitAll()")
```

**公开接口靠 yml / `SecurityFilterChain` 放行**（运行时单一信息源），Controller 方法上标注空 `@SecurityRequirements`（`io.swagger.v3.oas.annotations.security.SecurityRequirements`），由 `eagle-openapi-starter` 自动输出 `security: []` 与 `x-eagle-auth.public = true`：

```yaml
eagle:
  resource-server:
    permit-paths: [/products/**, /banners]
```

```java
@Operation(summary = "公开查询横幅")
@GetMapping("/banners")
@SecurityRequirements
public List<BannerResponse> listBanners() { ... }
```

**只有角色 / SpEL / 数据级判断才写 `@PreAuthorize`** —— 这是主流用法（`hasRole('admin')` 现有 44 处）：

```java
@PreAuthorize("hasRole('admin')")
@PreAuthorize("hasAnyRole('super_admin','operator')")
@PreAuthorize("#accountId == authentication.principal.id")
@PreAuthorize("hasRole('admin') or #accountId == authentication.principal.id")
```

## 入参校验

请求 `record` 用 Bean Validation，Controller 参数加 `@Valid`；`@PathVariable` / `@RequestParam` 同样要校验。

校验消息用 `{key}` 引用 i18n，**不硬编码中文**：

```java
public record CreateOrderRequest(
        @NotBlank(message = "{validation.order.no.required}") String orderNo,
        @NotNull @Min(value = 1, message = "{validation.order.amount.min}") BigDecimal totalAmount
) { }
```

## CORS

```java
config.setAllowedOriginPatterns(List.of("https://*.eagle.com"));  // 生产必须枚举具体域名
config.setAllowCredentials(true);
```

**禁止** `setAllowedOrigins(List.of("*"))` 与 `allowCredentials(true)` 同时使用（不兼容）。JWT 模式下 CSRF 默认关闭。

---

# 异常体系

```text
AppException（抽象基类，持有 ErrorCode）
├── NotFoundException    → 404
├── ForbiddenException   → 403（已认证但无权操作该资源）
├── ConflictException    → 409
├── DomainException      → 400（领域验证失败）
└── ServiceException     → 500（基础设施故障）
```

**禁止自定义新的 Exception 子类**，**禁止**直接抛 Java 标准异常：

```java
// ❌
throw new IllegalArgumentException("用户名不能为空");

// ✅ 统一 ErrorCode 工厂方法
throw OrderErrorCode.ORDER_NOT_FOUND.toNotFoundException();
throw OrderErrorCode.ORDER_ALREADY_CLOSED.toDomainException();
throw PaymentErrorCode.GATEWAY_ERROR.toServiceException(cause);
```

**选型注意**：现状 `toDomainException` 98 次、`toNotFoundException` 仅 4 次 —— 存在"查不到也抛 400"的语义漂移。**资源不存在必须用 `toNotFoundException()`**，让前端能按 404 区分，不要一律 `DomainException`。

**越权同理**：访问 / 操作他人的资源用 `toForbiddenException()`（403），不要用 `toDomainException()` 把越权混进 400。
若「资源存在与否」本身敏感（枚举 ID 可探测他人数据是否存在），改用 `toNotFoundException()` 返回 404 避免存在性泄漏。
`ForbiddenException` 与 Spring Security 的 `AccessDeniedException` 分工：前者是**业务判定**的越权（带 `errorCode`），
后者是 `@PreAuthorize` / filter chain 的**声明式**拒绝（无 `errorCode`），两者都由全局处理器映射到 403。

## 各层职责

| 层 | 职责 |
|---|---|
| Controller | **禁止 try-catch**，只做入参校验和响应封装 |
| Application | 只捕获**可处理**的异常，其余上抛 |
| Domain | 用 ErrorCode 工厂方法抛 `DomainException` |
| Infrastructure | 外部异常转 `ServiceException`，不直接上抛底层异常 |

## 定义 ErrorCode 枚举

只有三个固定元素；`getCode()` / `getMessageKey()` / `getDefaultMessage()` 由接口 default 方法委托给 `Meta`，**实现类不覆写**：

```java
public enum OrderErrorCode implements ErrorCode {

    ORDER_NOT_FOUND(50001, "error.order.not_found", "订单不存在"),
    ORDER_ALREADY_PAID(50002, "error.order.already_paid", "订单已支付");

    private final ErrorCode.Meta meta;                      // 唯一字段

    OrderErrorCode(int code, String messageKey, String defaultMessage) {
        this.meta = new ErrorCode.Meta(code, messageKey, defaultMessage);
    }

    @Override public ErrorCode.Meta meta() { return meta; } // 唯一覆写
}
```

## 号段分配（新建枚举前必查）

错误码是**对外 API 契约**，已发布的号不可变更。当前占用：

| 号段 | 归属（括号内为实际占用区间） |
|---|---|
| 400–503 | HTTP 标准与服务端通用码 `CommonErrorCode`（位于 `eagle-common-starter`） |
| 10000–10999 | 用户域 `UserErrorCode`（10001–10015） |
| 11000–11999 | 认证域 `AuthErrorCode`（11001–11073） |
| 12000–15999 | common-starter：`DataErrorCode`(12001–12006) / `OperationErrorCode`(13001–13006) / `FileErrorCode`(14001–14005) / `ExternalErrorCode`(15001–15003) |
| `16000–16999` | `AmqpErrorCode`（16001–16003） |
| `17000–17999` | `TenantContextErrorCode`（17001–17003，位于 `eagle-common-starter`） |
| `18000–18999` | `IdempotencyErrorCode`（18001–18003） |
| `20000–29999` | 系统管理域共享号段（跳号不重叠）：`SystemErrorCode`(20001–20003, 20005, 20007–20008, 20020) / `DictErrorCode`(20004, 20009–20011) / `LogErrorCode`(20006) |
| `30500–30599` | `MessageErrorCode`(30501–30502) / `AnnouncementErrorCode`(30551–30555) |
| `40000–40999` | `FileErrorCode`(system，40001–40013) |
| `41000–41999` | `TenantErrorCode`(system，41001–41015) |
| `90000–90999` | `LockErrorCode`（90001–90004） |

**新增取号**：starter 用 `18100–19999`；业务域用 `50000–89999`。**禁止**复用上表号段。

## i18n

- `messageKey` 格式 `error.{domain}.{result}`，与枚举常量对齐：`ORDER_NOT_FOUND` → `error.order.not_found`
- **双语文件 key 必须严格同步**：`messages_zh_CN.properties` / `messages_en.properties`（已由 `LayeredArchitectureTest` 与 `I18nMessagesSyncTest` 校验）
- 占位符用 `{0} {1}`（`MessageFormat`），**不用** `${}`（与 SpEL 冲突）
- properties 文件必须 UTF-8
- 第三个构造参数是 i18n 缺失时的兜底
- **业务日志不做 i18n**，只有最终用户可见的消息才需要

## 错误响应

由全局异常处理器统一返回，`errorCode` 仅 `AppException` 子类时携带：

```json
{
  "timestamp": "2026-04-12T09:00:00Z", "status": 404, "error": "Not Found",
  "message": "订单不存在", "path": "/api/orders/999", "errorCode": 50001
}
```

**禁止**在 message 中暴露表名、堆栈、SQL。

---

# OpenAPI

- Controller：类级 `@Tag` + 方法级 `@Operation`，必要时 `@ApiResponses` 标注错误码
- DTO 字段必须有 `@Schema`（含 `example`）；`requiredMode = REQUIRED` 与 `@NotNull/@NotBlank` **配套出现**
- 敏感字段（密码、Token）**禁止** `example` 暴露
- **禁止**把聚合根 / Entity 直接作为请求或响应

## `Pageable` 必须三注解齐全

```java
@GetMapping
public Page<UserResponse> queryUsers(@ParameterObject
                                     @Parameter(description = "分页参数（page 从 0 开始）")
                                     @PageableDefault Pageable pageable) { ... }
```

缺 `@ParameterObject` 会让 Swagger UI 把分页参数错误地渲染成 JSON 请求体。

## 离线 OpenAPI 与错误码契约快照（AI 编程单一真源）

- `eagle-openapi-starter` 自动输出面向前端与 AI 编程的机器可读契约元数据：
  - `x-eagle-auth`（解析方法级或类级 `@PreAuthorize` 的角色 / `platformAdmin` / `selfAllowed`，以及空 `@SecurityRequirements` 标注的 `public: true`）
  - `x-eagle-idempotent`（解析 `@Idempotent` 或 `Idempotency-Key` 请求头）
  - `x-eagle-pagination`（识别 `Pageable` / `Page` / `StablePage` 0-based 分页）
  - `x-eagle-errors`（解析 `@ApiResponse` 描述中的 `ERROR_NAME(12345)` 错误码提示；核心写接口与按 ID 查询接口应标注主要业务错误码）
  - `x-eagle-risk`（按 HTTP 方法自动标注 `read` / `write` / `destructive`）
  - `JSpecifyRecordModelConverter`：自动将 `@NullMarked` / `@Nullable` 同步到 Java `record` 的 OpenAPI 3.1 `required` 与 `["<type>", "null"]`（Request DTO 仅以约束/基本类型推导必填）
  - `deterministicOperationIdOpenApiCustomizer`：消除重载方法的随机数字后缀，保证 `operationId` 跨 JVM 稳定
- 修改任何对外 Controller、DTO 或 `ErrorCode` 后，**必须**离线同步契约快照：
  ```bash
  ./gradlew updateOpenApiContracts
  ```
  产物提交到 `docs/contracts/openapi/`（`auth.openapi.json`、`system.openapi.json`、`error-codes.json`），由双侧 `OpenApiContractSnapshotTest` 在默认离线 `./gradlew test` 中作为漂移门禁守护。

## 生产环境关闭

```yaml
springdoc:
  api-docs.enabled: false      # 禁止暴露 /v3/api-docs（结构泄漏）
  swagger-ui.enabled: false
```
