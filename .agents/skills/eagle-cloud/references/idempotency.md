# eagle-idempotency-starter — 接口幂等（TOKEN / BUSINESS_KEY / RESULT_CACHE）

## 何时使用

- 防重复下单 / 重复支付 / 重复提交
- 客户端 / 网关重试导致重复请求
- 已认证客户端在有限窗口内重试，使用 RESULT_CACHE 回放已完成结果

## 何时不要使用

- 查询接口（天然幂等）
- 消息消费幂等（用 `BaseEvent.eventId` + 唯一约束）

## 依赖与启用

```gradle
implementation 'com.eagle:eagle-idempotency-starter'
implementation 'com.eagle:eagle-redis-starter'   // Token 与结果缓存依赖 Redisson
```

```yaml
eagle.idempotency:
  token-expire-seconds: 300        # Token 模式有效期 5 min
  result-cache-seconds: 86400      # BUSINESS_KEY / RESULT_CACHE 缓存 24h
  key-prefix: "eagle:idempotency:"
```

引入后由 `IdempotencyAutoConfiguration` 自动装配 `IdempotencyAspect`、`IdempotencyTokenController`（暴露 `GET /idempotency/token`）、`IdempotencyBusinessKeyResolver` 与 `ServletIdempotencyTokenResolver`。

## 三种模式

| 模式 | 工作机制 | 重复请求行为 |
|---|---|---|
| `TOKEN` | 客户端先 `GET /idempotency/token` 取 Token，请求时 `X-Idempotency-Token` 头携带 | Token 已消费 → 返回 409 |
| `BUSINESS_KEY` | 用 SpEL 或 `IdempotencyKeyExtractor` 提取业务键，Redis 防重 | 24h 内同 key → 返回 409 |
| `RESULT_CACHE` | 使用请求头 Token、受信主体、方法、租户和参数摘要 | 已完成且摘要一致才回放，正在执行或结果不确定返回 409 |

## 核心 API

| 注解 / 类 | 用途 |
|---|---|
| `@Idempotent(mode, key, tokenHeader, message, keyExtractor)` | 方法注解 |
| `IdempotencyMode` | `TOKEN / BUSINESS_KEY / RESULT_CACHE` |
| `IdempotencyKeyExtractor` | 自定义键提取 SPI：`String extract(ProceedingJoinPoint joinPoint)`（注册为 Spring Bean，注解填 Bean 名） |
| `IdempotencyBusinessKeyResolver` | 业务键解析器（优先调用 `keyExtractor`，否则解析 `key` SpEL） |
| `IdempotencyTokenResolver` / `ServletIdempotencyTokenResolver` | Token Header 解析抽象与 Servlet 实现 |
| `IdempotencyAspect` | 幂等切面 |
| `IdempotencyTokenController` | Token 申请接口：`GET /idempotency/token` |
| `IdempotencyProperties` | 绑定 `eagle.idempotency.*` |
| `IdempotencyErrorCode` | 错误码 `18001–18003`（`DomainException` → HTTP 400） |

## 最小示例

```java
// 模式 1：TOKEN（默认）
// 步骤 a) 客户端先调 GET /idempotency/token 拿 Token
// 步骤 b) 请求时 Header X-Idempotency-Token: <token>
@PostMapping("/orders")
@Idempotent
public OrderResponse create(@Valid @RequestBody CreateOrderRequest request) {
    return orderService.create(request);
}

// 模式 2：BUSINESS_KEY（基于业务唯一标识）
@PostMapping("/payments")
@Idempotent(mode = IdempotencyMode.BUSINESS_KEY, key = "#request.orderNo")
public PaymentResponse pay(@Valid @RequestBody PayRequest request) {
    return paymentService.pay(request);
}

// 模式 3：RESULT_CACHE，调用方在重试时保持同一 X-Idempotency-Token 和同一组参数。
@PostMapping("/submissions")
@Idempotent(mode = IdempotencyMode.RESULT_CACHE)
public Receipt submit(@Valid @RequestBody Submission request) {
    return submissions.createOrReadOriginal(request);
}

// 自定义键提取器（注意入参为 ProceedingJoinPoint）
@Component("orderKeyExtractor")
public class OrderKeyExtractor implements IdempotencyKeyExtractor {
    @Override
    public String extract(ProceedingJoinPoint joinPoint) {
        CreateOrderRequest req = (CreateOrderRequest) joinPoint.getArgs()[0];
        return req.userId() + ":" + req.productId() + ":" + req.requestId();
    }
}

@PostMapping("/orders/v2")
@Idempotent(mode = IdempotencyMode.BUSINESS_KEY, keyExtractor = "orderKeyExtractor")
public OrderResponse createV2(@Valid @RequestBody CreateOrderRequest request) {
    return orderService.create(request);
}
```

## 配置项

| key | 类型 | 默认 | 说明 |
|---|---|---|---|
| `eagle.idempotency.token-expire-seconds` | long | `300` | Token 有效期（秒） |
| `eagle.idempotency.result-cache-seconds` | long | `86400` | 业务键 / 结果缓存 TTL（秒） |
| `eagle.idempotency.key-prefix` | String | `"eagle:idempotency:"` | Redis Key 前缀 |

## 常见错误

- ❌ 客户端调用 `POST /idempotency/token` → ✅ 真实接口为 **`GET /idempotency/token`**
- ❌ 模式名写 `KEY` → ✅ 真实是 **`BUSINESS_KEY`**
- ❌ 注解写 `ttl="5m"` → ✅ 没有 `ttl` 字段，统一用全局配置
- ❌ Header 名编造 → ✅ 默认 **`X-Idempotency-Token`**（可在注解 `tokenHeader` 覆盖）
- ❌ 查询接口加 `@Idempotent` → ✅ 仅用于写操作或异步通知

## 关联参考

- `references/redis.md` — Redisson 依赖与分布式锁/缓存说明
- `references/conventions.md` — 底座通用规范、DDD 分层、工程门禁与高频踩坑速查

## 结果回放边界

默认使用 Servlet 已认证主体名称，名称可能复用时实现 IdempotencyTokenResolver.resolveSubject 返回稳定账号 ID。缺少主体时拒绝。仅用于参数及返回值可完整 JSON 序列化的接口，确保权限校验先于缓存命中，方法入参包含所有会影响结果的请求字段。按服务隔离前缀。RESULT_CACHE 使用 result-v2 单键，升级时旧键自然过期，避免新旧协议同时受理写入。

占位和完成态各自使用 result-cache-seconds。写回中断或执行结果不确定时保留占位。跨过期、缓存丢失和进程重启的持久幂等由业务提供，在同一数据库事务中对租户、主体、操作和业务请求号加唯一约束，保存请求摘要和原回执。重复命中时比较摘要，摘要不一致返回冲突，禁止重复产生副作用。未提供持久约束的写接口不能依赖结果缓存保证只生效一次。
