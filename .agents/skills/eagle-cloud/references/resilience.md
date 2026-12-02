---
name: eagle-resilience
description: Use when adding fault tolerance or rate limiting to eagle-cloud services — Resilience4J CircuitBreaker / Retry / TimeLimiter with pre-configured eagle-default instance, @RateLimit declarative QPS/concurrency limiter (RateLimitBehavior, 429 via RateLimitExceptionHandler), annotation composition order
---

# eagle-resilience-starter — 熔断 / 重试 / 超时 / 声明式限流（Resilience4J）

## 何时使用

- 调用外部服务（`RestClient` / `@HttpExchange` / 第三方 HTTP API）需要熔断与超时保护
- 幂等查询或外部瞬时故障需要退避重试
- Controller 或应用服务入口需要单实例维度限流（`@RateLimit`）

## 何时不要使用

- 核心支付 / 扣库存 → 快速失败 + 告警，**不**加熔断掩盖问题
- 事务方法内 `@Retry`（事务已提交无法回滚）
- 非幂等操作（POST / PUT / DELETE）加 `@Retry`
- 集群全局精确限流 → `@RateLimit` 是单进程计数，集群维度应使用网关限流或 `eagle-redis-starter` 的 `RedisRateLimiter`

## 依赖与启用

```gradle
implementation project(':eagle-starter:eagle-resilience-starter')
```

引入后由 `EagleResilienceAutoConfiguration` 自动注册 `eagle-default` 实例（CircuitBreaker + Retry + TimeLimiter 三合一），并由 `EagleRateLimitAutoConfiguration` 注册 `RateLimitAspect` 与 `RateLimitExceptionHandler`。

```yaml
eagle:
  resilience:
    circuit-breaker:
      failure-rate-threshold: 50          # 错误率触发阈值（%）
      slow-call-rate-threshold: 100       # 慢调用率阈值（%）
      slow-call-duration-threshold: 2s    # 慢调用判定时长
      wait-duration-in-open-state: 30s    # 开路等待时长
      sliding-window-size: 100
      minimum-number-of-calls: 10
      permitted-number-of-calls-in-half-open-state: 10
    retry:
      max-attempts: 3                     # 最大重试次数（含首次）
      wait-duration: 500ms
      exponential-backoff-multiplier: 2.0
      exponential-max-wait-duration: 10s
    time-limiter:
      timeout-duration: 5s
      cancel-running-future: true
```

自定义实例通过 Resilience4J 原生配置叠加：

```yaml
resilience4j:
  circuitbreaker:
    instances:
      payment-gateway:
        failure-rate-threshold: 30
        wait-duration-in-open-state: 60s
```

> 默认 `ignoreExceptions` 已排除 `NullPointerException`、`IllegalStateException`、`IllegalArgumentException`（编程错误不计入下游故障熔断率）；业务 4xx 异常如需排除，在实例配置中显式追加。

## 核心 API

| 组件 / 注解 | 用途 |
|---|---|
| `@CircuitBreaker` / `@Retry` / `@TimeLimiter` | Resilience4J 注解，实例名可直接填 `"eagle-default"` |
| `@RateLimit` | 声明式限流注解（可标在方法或类上），底层创建 Resilience4J `RateLimiter` 与可选 `Bulkhead` |
| `RateLimitBehavior` | 限流策略枚举：`FAST_FAIL`（快速失败，默认）、`QUEUEING`（排队等待） |
| `RateLimitAspect` | 拦截 `@RateLimit`，超限时抛出 `RequestNotPermitted` 或 `BulkheadFullException` |
| `RateLimitExceptionHandler` | 全局异常处理器（`@RestControllerAdvice`），将上述限流异常统一映射为 HTTP `429` |
| `ResilienceProperties` | 绑定 `eagle.resilience.*` 默认实例配置 |

## 注解用法

### 1. `@RateLimit`（声明式单实例限流）

```java
// 1) 每秒最多 50 次请求，超过立即抛出 RequestNotPermitted → HTTP 429
@RateLimit(resource = "createOrder", qps = 50)
public OrderResponse createOrder(CreateOrderRequest request) {
    return orderService.create(request);
}

// 2) 排队等待，最长等待 1000ms
@RateLimit(qps = 10, behavior = RateLimitBehavior.QUEUEING, maxQueueingTimeMs = 1000)
public void sendSms(String phone) { ... }

// 3) 同时限制 QPS（RateLimiter）与最大并发数（Bulkhead）
@RateLimit(qps = 100, threads = 20)
public void heavyCall() { ... }
```

`@RateLimit` 参数默认值：`resource = ""`（空时自动取 `简单类名.方法名`）、`qps = 100`、`threads = 0`（0 表示不套 `Bulkhead`）、`behavior = RateLimitBehavior.FAST_FAIL`、`maxQueueingTimeMs = 500`。

### 2. `@CircuitBreaker`

```java
@CircuitBreaker(name = "eagle-default", fallbackMethod = "getStockFallback")
public StockResponse getStock(Long productId) {
    return inventoryClient.getStock(productId);
}

// fallback 签名：相同参数 + Throwable 尾参数（必须完全匹配）
private StockResponse getStockFallback(Long productId, Throwable t) {
    log.warn("circuit open for inventory, productId={}, reason={}", productId, t.getMessage());
    return StockResponse.unavailable();
}
```

### 3. `@Retry`（仅幂等查询）

```java
@Retry(name = "eagle-default", fallbackMethod = "findUserFallback")
@Transactional(readOnly = true)
public UserResponse findUser(Long userId) {
    return userClient.findById(userId);
}

private UserResponse findUserFallback(Long userId, Throwable t) {
    throw UserErrorCode.USER_SERVICE_UNAVAILABLE.toServiceException(t);
}
```

### 4. `@TimeLimiter`（配合 `CompletableFuture`）

```java
@TimeLimiter(name = "eagle-default")
@CircuitBreaker(name = "eagle-default", fallbackMethod = "fallback")
public CompletableFuture<String> asyncCall() {
    return CompletableFuture.supplyAsync(() -> heavyOperation());
}

private CompletableFuture<String> fallback(Throwable t) {
    return CompletableFuture.completedFuture("降级默认值");
}
```

## 注解组合顺序

多注解叠加时执行顺序（从外到内）：

```text
TimeLimiter → CircuitBreaker → Bulkhead → RateLimiter → Retry
```

```java
// ✅ 正确顺序
@TimeLimiter(name = "eagle-default")
@CircuitBreaker(name = "eagle-default", fallbackMethod = "fallback")
@Retry(name = "eagle-default")
public CompletableFuture<String> call() { ... }
```

## Micrometer 指标

自动暴露至 Prometheus：

| 指标 | 说明 |
|---|---|
| `resilience4j_circuitbreaker_state` | 熔断器状态 |
| `resilience4j_circuitbreaker_calls_total` | 调用次数分类 |
| `resilience4j_retry_calls_total` | 重试统计 |
| `resilience4j_timelimiter_calls_total` | 超时统计 |
| `resilience4j_ratelimiter_available_permissions` / `waiting_threads` | `@RateLimit` 可用令牌与等待线程 |

## 常见错误

- ❌ fallback 方法签名不含 `Throwable` 参数 → ✅ 必须是最后一个参数
- ❌ fallback 中再调同一外部依赖 → ✅ 禁止递归降级
- ❌ 非幂等操作加 `@Retry` → ✅ 仅幂等查询或业务上允许重复调用时才加
- ❌ `@TimeLimiter` 标注同步方法 → ✅ 仅对返回 `CompletableFuture` 的方法有效
- ❌ 事务方法内 `@Retry` → ✅ 事务已提交后重试无意义，抛出让调用方决策
- ❌ 误以为 `@RateLimit` 是集群级限流 → ✅ 它是单进程维度（总阈值 = `qps × 副本数`）；集群限流走网关或 `RedisRateLimiter`
- ❌ 引用已移除的 `eagle-ai-default` 实例或 `eagle-ai-starter` → ✅ 均已下线，统一使用 `eagle-default` 或自定义实例名

## 关联规则

- `.agents/rules/04-data.md` — 事务边界与超时控制
- `.agents/rules/09-gateway.md` — 网关入口限流与异常优先级
