# eagle-resilience-starter — 限流、熔断、重试与超时（Resilience4J）

## 何时使用

- 方法级单实例限流与并发隔离（`@RateLimit`）
- 调用外部 HTTP API 或不稳定依赖时需要熔断降级（`@CircuitBreaker`）
- 幂等查询遇瞬时网络抖动需要指数退避重试（`@Retry`）
- 异步调用需要超时保护（`@TimeLimiter`）

## 何时不要使用

- 集群维度全局限流 → `@RateLimit` 仅按**单实例进程**计数；多副本集群级限流请在网关层使用 Redis 令牌桶
- 核心支付 / 扣库存强一致写链路 → 不要用 `@CircuitBreaker` 掩盖故障或用 `@Retry` 重复执行非幂等写操作
- `@Transactional` 事务方法内部加 `@Retry` → 事务异常边界容易混乱，应在事务外层按幂等语义重试

## 依赖与启用

```gradle
implementation project(':eagle-starter:eagle-resilience-starter')
```

> `spring-webmvc`、`jakarta.servlet-api`、`resilience4j-micrometer`、`spring-boot-starter-actuator` 为 `compileOnly`，由消费方按需引入。

引入后自动加载两份配置：

1. **`EagleResilienceAutoConfiguration`**：使用 `eagle.resilience.*` 配置默认 `CircuitBreakerRegistry`、`RetryRegistry`、`TimeLimiterRegistry`（可在 `@CircuitBreaker`、`@Retry`、`@TimeLimiter` 中引用 `"eagle-default"` 或任意实例名，也可叠加 Resilience4J 原生 `resilience4j.*` 配置覆盖）。
2. **`EagleRateLimitAutoConfiguration`**：注册 `RateLimiterRegistry`、`BulkheadRegistry`、`RateLimitAspect`；在 Servlet Web 环境下注册最高优先级 `RateLimitExceptionHandler`（将 `RequestNotPermitted` 与 `BulkheadFullException` 转为 HTTP 429 `ErrorResult`，错误码 `CommonErrorCode.TOO_MANY_REQUESTS`）。

```yaml
eagle:
  resilience:
    circuit-breaker:
      failure-rate-threshold: 50
      slow-call-rate-threshold: 100
      slow-call-duration-threshold: 2s
      wait-duration-in-open-state: 30s
      sliding-window-size: 100
      minimum-number-of-calls: 10
      permitted-number-of-calls-in-half-open-state: 10
    retry:
      max-attempts: 3
      wait-duration: 500ms
      exponential-backoff-multiplier: 2.0
      exponential-max-wait-duration: 10s
    time-limiter:
      timeout-duration: 5s
      cancel-running-future: true
```

## 核心 API

| 注解 / 类 | 用途 |
|---|---|
| `@RateLimit(resource, qps, threads, behavior, maxQueueingTimeMs)` | 声明式单实例限流，可标注在方法或类上（方法级优先于类级）；`qps` 刷新周期固定 1s（向下取整，最小 1）；`threads > 0` 时叠加 `Bulkhead` 限制并发 |
| `RateLimitBehavior` | `FAST_FAIL`（立即拒绝）或 `QUEUEING`（最多等待 `maxQueueingTimeMs`）；已不再提供 `WARM_UP` |
| `RateLimitAspect` | 拦截 `@RateLimit`，按资源名懒创建并缓存 `RateLimiter` / `Bulkhead` 实例 |
| `RateLimitExceptionHandler` | `@Order(Ordered.HIGHEST_PRECEDENCE)` `@RestControllerAdvice`（仅 Servlet Web），将限流与并发满载异常转为 HTTP 429 |
| `ResilienceProperties` | 配置属性类（前缀 `eagle.resilience`），`circuit-breaker.ignore-exceptions` 默认忽略 `NullPointerException`、`IllegalStateException`、`IllegalArgumentException`（精确类型匹配） |

## 最小示例

```java
// 1) @RateLimit 单实例限流（触发返回 HTTP 429）
@RestController
@RequestMapping("/api/orders")
public class OrderController {

    // 每秒最多 50 次请求，超过快速失败
    @RateLimit(resource = "createOrder", qps = 50)
    @PostMapping
    public OrderResponse createOrder(@RequestBody CreateOrderRequest req) { ... }

    // 排队削峰（最长等待 1000ms），同时限制最大并发 20
    @RateLimit(qps = 10, threads = 20, behavior = RateLimitBehavior.QUEUEING, maxQueueingTimeMs = 1000)
    @PostMapping("/sms")
    public void sendSms(@RequestParam String phone) { ... }
}

// 2) @CircuitBreaker / @Retry / @TimeLimiter
@Service
@RequiredArgsConstructor
public class InventoryQueryService {

    private final InventoryClient inventoryClient;

    // 组合顺序（外 → 内）：TimeLimiter -> CircuitBreaker -> Bulkhead -> RateLimiter -> Retry
    @TimeLimiter(name = "eagle-default")
    @CircuitBreaker(name = "eagle-default", fallbackMethod = "getStockFallback")
    @Retry(name = "eagle-default")
    public CompletableFuture<StockResponse> getStockAsync(Long productId) {
        return CompletableFuture.supplyAsync(() -> inventoryClient.getStock(productId));
    }

    // fallback 参数必须与原方法一致并在末尾追加 Throwable
    private CompletableFuture<StockResponse> getStockFallback(Long productId, Throwable t) {
        return CompletableFuture.completedFuture(StockResponse.unavailable());
    }
}
```

## 配置项

| key | 类型 | 默认 | 说明 |
|---|---|---|---|
| `eagle.resilience.circuit-breaker.failure-rate-threshold` | float | `50` | 错误率开路阈值（百分比） |
| `eagle.resilience.circuit-breaker.slow-call-rate-threshold` | float | `100` | 慢调用率开路阈值（百分比） |
| `eagle.resilience.circuit-breaker.slow-call-duration-threshold` | Duration | `2s` | 慢调用耗时判定阈值 |
| `eagle.resilience.circuit-breaker.wait-duration-in-open-state` | Duration | `30s` | Open 状态持续时间 |
| `eagle.resilience.circuit-breaker.sliding-window-size` | int | `100` | 滑动窗口大小（COUNT 模式调用次数） |
| `eagle.resilience.circuit-breaker.minimum-number-of-calls` | int | `10` | 触发熔断计算的最小调用数 |
| `eagle.resilience.circuit-breaker.permitted-number-of-calls-in-half-open-state` | int | `10` | 半开状态试探放行次数 |
| `eagle.resilience.circuit-breaker.ignore-exceptions` | `List<Class<? extends Throwable>>` | `NPE, IllegalStateException, IllegalArgumentException` | 不计入失败率的精确异常类列表（不含子类） |
| `eagle.resilience.retry.max-attempts` | int | `3` | 最大尝试次数（含首次调用） |
| `eagle.resilience.retry.wait-duration` | Duration | `500ms` | 重试基础等待时长 |
| `eagle.resilience.retry.exponential-backoff-multiplier` | double | `2.0` | 指数退避乘数（`<= 1.0` 时为固定间隔） |
| `eagle.resilience.retry.exponential-max-wait-duration` | Duration | `10s` | 指数退避最大等待上限 |
| `eagle.resilience.time-limiter.timeout-duration` | Duration | `5s` | 异步调用超时时长 |
| `eagle.resilience.time-limiter.cancel-running-future` | boolean | `true` | 超时后是否取消运行中的 Future |

## 常见错误

- ❌ 把 `@RateLimit` 当集群总 QPS 限流 → ✅ 多实例下集群总阈值 = `qps × 副本数`，集群限流放在网关层
- ❌ `@RateLimit` 标注在类上时依赖 `resource` 属性聚合计数 → ✅ 类级注解会忽略 `resource`，各方法仍按 `简单类名.方法名` 独立计量
- ❌ `@TimeLimiter` 标注在同步返回对象的方法上 → ✅ `@TimeLimiter` 仅支持返回 `CompletableFuture` 等异步类型的方法
- ❌ `fallbackMethod` 遗漏 `Throwable` 尾参数 → ✅ 签名必须为原方法参数 + `Throwable`

## 关联规则

- `.agents/rules/04-data.md` — 超时与远程调用边界
- `.agents/rules/03-api-error.md` — 统一错误响应结构
