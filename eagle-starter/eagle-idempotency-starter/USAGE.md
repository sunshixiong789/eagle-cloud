# eagle-idempotency-starter — 接口幂等（Token / BUSINESS_KEY / RESULT_CACHE）

## 何时使用

- 防重复下单 / 重复支付 / 重复提交
- 客户端 / 网关重试导致重复请求
- 第三方异步通知防重（结果缓存模式对幂等重试友好）

## 何时不要使用

- 查询接口（天然幂等）
- 消息消费幂等（用 `eventId` + 唯一约束）

## 依赖与启用

```gradle
implementation project(':eagle-starter:eagle-idempotency-starter')   // 已传递 api eagle-redis-starter
```

```yaml
eagle.idempotency:
  token-expire-seconds: 300        # Token 模式有效期 5 min
  result-cache-seconds: 86400      # BUSINESS_KEY / RESULT_CACHE 缓存 24h
  key-prefix: "eagle:idempotency:"
```

- `IdempotencyTokenController` 自动暴露 Token 申请接口：`GET /idempotency/token`。
- 同时支持 Servlet（`ServletIdempotencyTokenResolver`）与 WebFlux（`ReactiveIdempotencyTokenResolver` + `ReactiveIdempotencyTokenWebFilter`），也可注册自定义 `IdempotencyTokenResolver` Bean 覆盖请求头读取方式。

## 三种模式

| 模式 | 工作机制 | 重复请求行为 |
|---|---|---|
| `TOKEN` | 客户端先 `GET /idempotency/token` 取 Token，请求时通过 `tokenHeader`（默认 `X-Idempotency-Token`）携带 | 缺 Token / Token 无效或已消费 → 抛 `DomainException`（HTTP **400**） |
| `BUSINESS_KEY` | 按 `keyExtractor` → SpEL `key` → 首参字段 `@IdempotencyKey` 提取业务键，Redis `setIfAbsent` 防重 | 缓存期内同 key → 抛 `DomainException`（HTTP **400**） |
| `RESULT_CACHE` | 仅从请求头 `tokenHeader`（默认 `X-Idempotency-Token`）取键（不读取 `key`/`keyExtractor`/`@IdempotencyKey`，也不消费 Token）；首次执行后按 `{keyPrefix}result:{token}` 缓存结果 | 重复请求命中缓存直接返回首次结果 |

## 核心 API

| 注解 / 类 | 用途 |
|---|---|
| `@Idempotent(mode, key, tokenHeader, message, keyExtractor)` | 方法注解（注：当前切面未读取 `message` 属性，提示文案由 `IdempotencyErrorCode` 决定） |
| `@IdempotencyKey(prefix)` | 标注在请求 DTO 字段上，供 `BUSINESS_KEY` 模式自动拼键（`prefix:value\|...`） |
| `IdempotencyMode` | `TOKEN / BUSINESS_KEY / RESULT_CACHE` |
| `IdempotencyKeyExtractor` | 自定义键提取扩展点：`String extract(ProceedingJoinPoint joinPoint)`（注册 Bean 后在 `keyExtractor` 填 Bean 名） |
| `IdempotencyTokenResolver` | Token 请求头解析 SPI（Servlet / WebFlux 各自提供默认实现） |
| `IdempotencyAspect` | 幂等切面 |
| `IdempotencyTokenController` | `GET /idempotency/token` 接口 |
| `IdempotencyErrorCode` | `IDEMPOTENCY_TOKEN_MISSING(40001)`、`IDEMPOTENCY_TOKEN_INVALID(40002)`、`IDEMPOTENCY_DUPLICATE_REQUEST(40003)`（均为 HTTP 400 `DomainException`） |

## 最小示例

```java
// 模式 1：TOKEN（默认）
// 步骤 a) 客户端先调 GET /idempotency/token 拿 Token
// 步骤 b) 请求时携带 Header X-Idempotency-Token: <token>
@PostMapping("/orders")
@Idempotent
public OrderResponse create(@Valid @RequestBody CreateOrderRequest request) {
    return orderService.create(request);
}

// 模式 2：BUSINESS_KEY（基于 SpEL 业务唯一标识）
@PostMapping("/payments")
@Idempotent(mode = IdempotencyMode.BUSINESS_KEY, key = "#request.orderNo")
public PaymentResponse pay(@Valid @RequestBody PayRequest request) {
    return paymentService.pay(request);
}

// 模式 2b：BUSINESS_KEY + 字段注解 @IdempotencyKey（无需写 SpEL）
public record CreateTransferRequest(
        @IdempotencyKey(prefix = "from") Long fromAccountId,
        @IdempotencyKey(prefix = "req") String requestId
) {}

// 模式 3：RESULT_CACHE（重试友好；键直接取自请求头 X-Idempotency-Token 或自定义 tokenHeader）
@PostMapping("/notify/wechat")
@Idempotent(mode = IdempotencyMode.RESULT_CACHE, tokenHeader = "X-Idempotency-Key")
public String wechatNotify(@RequestBody WechatNotifyRequest request) {
    return paymentNotifyService.handle(request);
}

// 自定义键提取器（注意入参是 ProceedingJoinPoint）
@Component("orderKeyExtractor")
public class OrderKeyExtractor implements IdempotencyKeyExtractor {
    @Override
    public String extract(ProceedingJoinPoint joinPoint) {
        CreateOrderRequest req = (CreateOrderRequest) joinPoint.getArgs()[0];
        return req.getUserId() + ":" + req.getProductId() + ":" + req.getRequestId();
    }
}

@PostMapping("/orders/v2")
@Idempotent(mode = IdempotencyMode.BUSINESS_KEY, keyExtractor = "orderKeyExtractor")
public OrderResponse createV2(@RequestBody CreateOrderRequest req) { ... }
```

## 配置项

| key | 类型 | 默认 | 说明 |
|---|---|---|---|
| `eagle.idempotency.token-expire-seconds` | long | `300` | Token 有效期 |
| `eagle.idempotency.result-cache-seconds` | long | `86400` | 业务键 / 结果缓存 TTL |
| `eagle.idempotency.key-prefix` | String | `eagle:idempotency:` | Redis Key 前缀 |

## 常见错误

- ❌ 申请 Token 调用 `POST /idempotency/token` → ✅ 接口映射为 **`GET /idempotency/token`**
- ❌ `RESULT_CACHE` 模式配 `key = "#request.id"` → ✅ 该模式只读取 `tokenHeader`（默认 `X-Idempotency-Token`），忽略 `key`
- ❌ `IdempotencyKeyExtractor` 写 `extract(Object[] args)` → ✅ 正确签名为 **`extract(ProceedingJoinPoint joinPoint)`**
- ❌ 认为重复请求返回 HTTP 409 → ✅ 当前抛出 `IdempotencyErrorCode.*.toDomainException()`，统一返回 HTTP **400**
- ❌ 查询接口加 `@Idempotent` → ✅ 仅写操作

## 关联规则

- `.agents/rules/03-api-error.md`
