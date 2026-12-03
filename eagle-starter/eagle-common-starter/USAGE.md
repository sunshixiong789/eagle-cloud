# eagle-common-starter — 核心基础设施（异常、事件、锁接口、异步、指标、压测）

## 何时使用

**所有业务模块的依赖底座**——其他 starter 都依赖此模块。提供：

- 领域事件基类：`BaseEvent`（注：JPA 聚合根 `BaseAggregateRoot<T>` 与子实体 `BaseEntity` 位于 `eagle-data-jpa-starter` 的 `com.eagle.datajpa.base`）
- 异常体系：`AppException` + `ErrorCode` 接口（`Meta` record 与 `meta()`，6 个工厂方法，5 个具体异常类含 `ForbiddenException`）
- 通用错误码枚举：
  `CommonErrorCode / DataErrorCode / FileErrorCode / OperationErrorCode / ExternalErrorCode / LockErrorCode`
- 全局异常处理器：Servlet 环境加载 `GlobalExceptionHandler`
- 异步线程池：`@Bean("taskExecutor")`，启用 `@EnableAsync` + `@EnableScheduling`；支持 `spring.threads.virtual.enabled` 切换虚拟线程及 `eagle.async.*` 配置
- i18n 静态工具与配置：`MessageSourceUtil`、`I18nConfig`（`AcceptHeaderLocaleResolver`，默认 `zh_CN`，支持 `zh_CN / zh_TW / en`）
- 业务指标：`BusinessMetrics`（Micrometer 封装）
- 分布式锁抽象：`DistributedLock`（当前仓库由 `eagle-redis-starter` 提供 `RedisDistributedLock` 实现）
- 告警 SPI：`AlertService`、`AlertEvent`、`AlertSeverity`、`LoggingAlertService`、`WebhookAlertService`、`WebhookFormat`、`AlertWebhookProperties`
- 日志脱敏工具：`LogMask`（`phone` / `email` / `idCard` / `token`）
- 通用 DTO 与常量：`Result<T>`、`ErrorResult`、`EagleUser`、`SecurityConstants`、`CacheConstants`、`CommonConstants`、`HttpClientProperties`
- 全链路灰度 / 压测与上下文透传：`PressureTestFilter` / `PressureTestContext`（支持 `X-Eagle-Gray: true` 或灰度标签如 `canary`、MDC `gray`）、`GrayLoadBalancerAutoConfiguration`（配合 Consul `metadata.gray` 全链路灰度路由）、`RequestIdMdcFilter`

## 依赖与启用

```gradle
implementation project(':eagle-starter:eagle-common-starter')
```

无需额外配置即生效。应用统一基于 Servlet / Spring MVC：

```gradle
implementation 'org.springframework.boot:spring-boot-starter-webmvc'
```

## 核心 API

### 领域事件基类

| 类 | 说明 |
|---|---|
| `BaseEvent` | 领域事件基类：`String eventId`（time-ordered UUID）+ `LocalDateTime occurredOn` + `getEventType()` |

> JPA 持久化基类 `BaseAggregateRoot<T>` 与 `BaseEntity` 已迁入 `eagle-data-jpa-starter`（`com.eagle.datajpa.base`），详见 [`eagle-data-jpa-starter/USAGE.md`](../eagle-data-jpa-starter/USAGE.md)。

### 异常体系

| 类 | HTTP | 用途 |
|---|---|---|
| `AppException` | — | 抽象基类 |
| `DomainException` | 400 | 领域规则违反 / 参数业务校验失败 |
| `ForbiddenException` | 403 | 权限不足 / 禁止访问 |
| `NotFoundException` | 404 | 资源不存在 |
| `ConflictException` | 409 | 业务状态冲突 / 唯一性冲突 |
| `ServiceException` | 500 | 基础设施 / 外部服务故障 |
| `ErrorCode` | — | 错误码接口（业务方实现枚举，覆写 `Meta meta()`） |

### `ErrorCode` 工厂方法

```java
errorCode.toNotFoundException(args...)
errorCode.toConflictException(args...)
errorCode.toDomainException(args...)
errorCode.toForbiddenException(args...)
errorCode.toServiceException(args...)
errorCode.toServiceException(Throwable cause)   // 异常链
```

### 分布式锁

```java
public interface DistributedLock {
    <T> T tryLock(String lockKey, long waitTime, long leaseTime, Supplier<T> supplier);

    default void tryLock(String lockKey, long waitTime, long leaseTime, Runnable runnable);

    default <T> T tryLock(String lockKey, Supplier<T> supplier);     // 默认 wait=3s, lease=30s

    default void tryLock(String lockKey, Runnable runnable);

    default boolean tryRunIfAbsent(String lockKey, long leaseTime, Runnable runnable); // wait=0 非阻塞抢锁（定时任务并发防重）
}
```

参数单位是 **`long` 秒**，**不是 `Duration`**。失败抛 `ServiceException(LockErrorCode.LOCK_ACQUIRE_FAILED)`。

### 工具类与 SPI

| 类 | 用途 |
|---|---|
| `MessageSourceUtil`（静态） | `getMessage(code [, args, defaultMessage, locale])` |
| `BusinessMetrics` | `incrementOrderCreated(channel)` / `incrementOrderCancelled(reason)` / `incrementPaymentSuccess(method)` / `incrementPaymentFailed(reason)` / `incrementInventoryDeducted(warehouseId)` / `incrementInventoryInsufficient()` / `incrementRateLimited(resource)` / `incrementCircuitBreaker(service)` / `startTimer()` + `recordDuration(op, sample)` / `recordDuration(op, durationMs)` |
| `LogMask`（静态） | `phone(String)` / `email(String)` / `idCard(String)` / `token(String)` 敏感日志脱敏 |
| `AlertService` | 告警 SPI：`send(AlertEvent)`，默认由 `LoggingAlertService` 注册为兜底 Bean；配置 `eagle.alert.webhook.url` 后自动切换为 `WebhookAlertService` |

### DTO

| 类 | 用途 |
|---|---|
| `Result<T>` | `static success(data)` / `success()` / `error(msg)` / `error(code, msg)`，字段 `code/message/data` |
| `EagleUser` | 继承 Spring Security `User`，含 `id`（`Long`，JSON 序列化为 String）、`name`、`phone`、`avatar`、`attributes` |

## 最小示例

```java
// 领域事件（继承 BaseEvent）
public class OrderCancelledEvent extends BaseEvent {
    private final Long orderId;
    private final String orderNo;

    public OrderCancelledEvent(Long orderId, String orderNo) {
        super();
        this.orderId = orderId;
        this.orderNo = orderNo;
    }
    // getters
}

// 抛异常
throw OrderErrorCode.ORDER_NOT_FOUND.toNotFoundException();
throw OrderErrorCode.ORDER_TIMEOUT.toDomainException();
throw CommonErrorCode.ACCESS_DENIED.toForbiddenException();

// 分布式锁（Supplier）
return lock.tryLock("order:" + orderId, 5L, 30L, () -> orderService.process(orderId));

// 默认参数（wait=3s, lease=30s）
lock.tryLock("user:update:" + userId, () -> userService.update(userId));

// 业务指标
metrics.incrementOrderCreated("app");

Timer.Sample sample = metrics.startTimer();
try {
    inventory.deduct(...);
    metrics.recordDuration("inventory.deduct", sample);
} catch (Exception e) {
    metrics.incrementInventoryInsufficient();
    throw e;
}
```

## 配置项

### Webhook 告警配置（`eagle.alert.webhook.*`）

> 遵循 Starter 无总开关约定：配置了 `eagle.alert.webhook.url` 即自动激活 `WebhookAlertService`（同时仍委托 `LoggingAlertService` 保留结构化日志）。

| key | 类型 | 默认 | 说明 |
|---|---|---|---|
| `eagle.alert.webhook.url` | String | — | Webhook 接收地址（飞书/钉钉/企微/Slack/自建）；不配则仅记日志 |
| `eagle.alert.webhook.format` | enum | `GENERIC` | 载荷格式：`GENERIC` / `FEISHU` / `DINGTALK` / `WECOM` / `SLACK` |
| `eagle.alert.webhook.bearer-token` | String | — | 可选鉴权 Bearer Token |
| `eagle.alert.webhook.min-severity` | enum | `ERROR` | 触发 Webhook 推送的最低级别 |
| `eagle.alert.webhook.connect-timeout` | Duration | `3s` | 连接超时 |
| `eagle.alert.webhook.read-timeout` | Duration | `5s` | 请求超时 |

### 异步线程池配置（`eagle.async.*`）

| key | 类型 | 默认 | 说明 |
|---|---|---|---|
| `eagle.async.thread-name-prefix` | String | `eagle-async-` | 异步线程名前缀 |
| `eagle.async.concurrency-limit` | int | `-1` | 虚拟线程模式下最大并发数（`-1` 不限制） |
| `eagle.async.await-termination-seconds` | int | `30` | 停机等待任务完成时间（秒） |

> 开启 `spring.threads.virtual.enabled=true` 时，`AsyncConfig` 自动切换为虚拟线程 `SimpleAsyncTaskExecutor`；否则注册平台线程池（见下文）。
> 两种模式下均默认装配 `EagleContextPropagatingTaskDecorator`，自动将主线程的 MDC（`traceId` / `spanId` / `requestId` / `gray`）、`PressureTestContext` 灰度标签以及 Micrometer / OpenTelemetry 上下文透传到异步线程并在结束时安全清理。

### 分布式锁配置（`eagle.lock.*`）

> `LockProperties` 中保留了 `MQ` 枚举与字段定义，但当前仓库仅 `eagle-redis-starter` 提供 `DistributedLock` 实现（无 MQ 锁实现）。

| key | 类型 | 默认 | 说明 |
|---|---|---|---|
| `eagle.lock.type` | enum | `REDIS` | 锁实现类型：`REDIS` / `MQ`（当前仅 `REDIS` 有实现） |
| `eagle.lock.granularity` | enum | `PER_KEY` | MQ 预留：锁粒度 `PER_KEY` / `SHARED_TOPIC` |
| `eagle.lock.topic-prefix` | String | `eagle-lock-` | MQ 预留：PER_KEY topic 前缀 |
| `eagle.lock.shared-topic` | String | `eagle-lock-shared` | MQ 预留：SHARED_TOPIC 共用 topic |
| `eagle.lock.invisible-duration-seconds` | int | `30` | MQ 预留：锁不可见时长 |
| `eagle.lock.consumer-group` | String | `eagle-lock-consumer` | MQ 预留：消费者组 |
| `eagle.lock.keys` | List | `[]` | MQ 预留：管理的 lockKey 列表 |
| `eagle.lock.auto-init-token` | boolean | `false` | MQ 预留：启动时自动发布 token |
| `eagle.lock.poll-interval-seconds` | int | `1` | MQ 预留：轮询超时 |

## 线程池配置

`@Bean("taskExecutor")` 由 `AsyncConfig` 注册（`spring.threads.virtual.enabled=false` 时）：

| 参数 | 值 |
|---|---|
| corePoolSize | CPU 核心数 |
| maxPoolSize | CPU × 2 |
| queueCapacity | 200 |
| keepAlive | 60s |
| 拒绝策略 | `CallerRunsPolicy`（背压） |
| 优雅关闭 | `waitForTasksToComplete=true`，`awaitTermination=eagle.async.await-termination-seconds`（默认 30s） |

`@Async` 默认使用此池；指定其他池用 `@Async("xxx")`。

## 常见错误

- ❌ 直接抛 `IllegalArgumentException` → ✅ `errorCode.toXxxException()`
- ❌ 自定义新 Exception 子类 → ✅ 用现有 5 类具体异常（`DomainException` / `ForbiddenException` / `NotFoundException` / `ConflictException` / `ServiceException`）
- ❌ DistributedLock 传 `Duration` → ✅ 传 `long` 秒
- ❌ 引用 Bean 名 `eagleTaskExecutor` → ✅ 实际名为 `taskExecutor`
- ❌ 在 `eagle-common-starter` 中寻找 `BaseAggregateRoot` / `BaseEntity` → ✅ 它们位于 `eagle-data-jpa-starter`（`com.eagle.datajpa.base`）

## 关联规则

- `.agents/rules/02-architecture.md` — DDD 分层
- `.agents/rules/03-api-error.md` — 异常体系
- `.agents/rules/04-data.md` — 事件 + 事务
- `.agents/rules/00-core.md` — 核心约定
