---
name: eagle-common
description: Use when working with DDD base classes (BaseAggregateRoot, BaseEntity), AppException/ErrorCode hierarchy (including ForbiddenException), BaseEvent, DistributedLock interface, MessageSourceUtil, LogMask, AlertService, BusinessMetrics, EagleUser, EagleAsyncProperties/AsyncConfig, or AbstractLayeredArchitectureTest in eagle-cloud projects
---

# eagle-common-starter — 核心基础设施（基类、异常、事件、锁接口、通用工具）

## 何时使用

**所有业务模块的依赖底座**——其他 starter 都依赖此模块。提供：

- DDD 基类：`BaseAggregateRoot<T>`、`BaseEntity`
- 领域事件基类：`BaseEvent`
- 异常体系：`AppException` + `ErrorCode` 接口（5 个异常子类与工厂方法）
- 通用错误码枚举：`CommonErrorCode` / `DataErrorCode` / `FileErrorCode` / `OperationErrorCode` / `ExternalErrorCode` / `LockErrorCode`
- 全局异常处理器：Servlet 环境加载 `GlobalExceptionHandler`
- 异步线程池：`AsyncConfig` 注册 `@Bean("taskExecutor")`，启用 `@EnableAsync` + `@EnableScheduling`（支持虚拟线程开关与并发上限控制）
- 日志脱敏工具：`LogMask`（`phone` / `email` / `idCard` / `token`）
- 告警 SPI：`AlertService` / `AlertEvent` / `AlertSeverity`（默认 `LoggingAlertService`；配置 `eagle.alert.webhook.url` 时自动装配 `WebhookAlertService`，支持 `GENERIC` / `FEISHU` / `DINGTALK` / `WECOM` / `SLACK`）
- i18n 静态工具：`MessageSourceUtil`
- 业务指标：`BusinessMetrics`（Micrometer 封装）
- 分布式锁抽象：`DistributedLock`（当前实现由 `eagle-redis-starter` 提供）
- 通用 DTO：`ErrorResult`、`EagleUser`（`Result<T>` 仅兼容保留，REST API 按 ADR-0002 不使用包装类）
- 全链路灰度 / 压测与追踪 MDC：`PressureTestContext` / `PressureTestFilter`（`X-Eagle-Gray` 染色与 MDC `gray`）、`GrayLoadBalancerAutoConfiguration`（按 Consul `metadata.gray` 路由与基线降级）、`RequestIdMdcFilter`
- ArchUnit 共享基类（`testFixtures`）：`AbstractLayeredArchitectureTest`

## 依赖与启用

```gradle
implementation project(':eagle-starter:eagle-common-starter')
implementation 'org.springframework.boot:spring-boot-starter-webmvc'

// 业务服务架构测试复用：
testImplementation testFixtures(project(':eagle-starter:eagle-common-starter'))
```

引入即由 `EagleCommonAutoConfiguration` 与 `AsyncConfig` 自动生效，无需额外注解。

## 核心 API

### DDD 基类

| 类 | 说明 |
|---|---|
| `BaseAggregateRoot<T>` | 聚合根：`Long id` + 审计字段 + `@Version Long version` + `registerEvent()`（Spring Data `AbstractAggregateRoot`），禁止暴露 public setter 和 `@Builder` |
| `BaseEntity` | 子实体：同上但**无事件能力**，`@Getter @Setter`（由聚合根级联管理） |
| `BaseEvent` | 领域事件基类：`String eventId`（time-ordered UUID）+ `LocalDateTime occurredOn` + `getEventType()` |

**审计字段名**（注意——不是 `createdAt/updatedAt`）：`createBy`、`updateBy`、`createTime`、`updateTime`（`Long` + `LocalDateTime`）。

### 异常体系

| 类 | HTTP | 用途 |
|---|---|---|
| `AppException` | — | 抽象基类（持有 `ErrorCode`） |
| `NotFoundException` | 404 | 资源不存在（存在性敏感的越权也优先返回 404 防枚举） |
| `ForbiddenException` | 403 | 已认证但业务判定无权操作该资源 |
| `ConflictException` | 409 | 业务冲突（重复键、状态冲突） |
| `DomainException` | 400 | 领域规则 / 不变性校验失败 |
| `ServiceException` | 500 | 基础设施 / 外部服务故障 |
| `ErrorCode` | — | 错误码接口（业务方实现枚举，通过 `ErrorCode.Meta` 委托实现） |

### `ErrorCode` 工厂方法

```java
errorCode.toNotFoundException(args...)
errorCode.toForbiddenException(args...)
errorCode.toConflictException(args...)
errorCode.toDomainException(args...)
errorCode.toServiceException(args...)
errorCode.toServiceException(Throwable cause)
```

### 分布式锁

```java
public interface DistributedLock {
    <T> T tryLock(String lockKey, long waitTime, long leaseTime, Supplier<T> supplier);

    default void tryLock(String lockKey, long waitTime, long leaseTime, Runnable runnable);

    default <T> T tryLock(String lockKey, Supplier<T> supplier);     // 默认 wait=3s, lease=30s

    default void tryLock(String lockKey, Runnable runnable);

    default boolean tryRunIfAbsent(String lockKey, long leaseTime, Runnable runnable);
}
```

参数单位是 **`long` 秒**，**不是 `Duration`**。失败抛 `ServiceException(LockErrorCode.LOCK_ACQUIRE_FAILED)`。

### 工具类、告警 SPI 与 DTO

| 类 | 用途 |
|---|---|
| `LogMask`（静态） | `phone(String)` / `email(String)` / `idCard(String)` / `token(String)`，仅用于日志脱敏 |
| `AlertService`（SPI） | `send(AlertEvent event)`；默认实现 `LoggingAlertService` 输出结构化 ERROR 日志供 WebhookAppender 接管，可注册自定义 `@Bean` 替换 |
| `MessageSourceUtil`（静态） | `getMessage(code [, args, defaultMessage, locale])` |
| `BusinessMetrics` | `incrementOrderCreated(channel)` / `incrementPaymentSuccess(method)` / `incrementPaymentFailed(reason)` / `incrementInventoryDeducted(warehouseId)` / `incrementInventoryInsufficient()` / `incrementRateLimited(resource)` / `incrementCircuitBreaker(service)` / `startTimer()` + `recordDuration(op, sample)` |
| `EagleUser` | 继承 Spring Security `User`，字段：`id`（Jackson 3 `ToStringSerializer`）/ `username` / `name` / `phone` / `avatar` / `attributes` |
| `ErrorResult` | 全局异常响应体：`timestamp` / `status` / `error` / `message` / `path` / `errorCode`（仅 `AppException` 携带） |

## 最小示例

```java
// 聚合根
@Entity
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Order extends BaseAggregateRoot<Order> {
    private String orderNo;

    public static Order create(String orderNo) {
        Order o = new Order();
        o.orderNo = orderNo;
        return o;
    }

    public void cancel() {
        registerEvent(new OrderCancelledEvent(getId(), orderNo));
    }
}

// 抛异常
throw OrderErrorCode.ORDER_NOT_FOUND.toNotFoundException();
throw OrderErrorCode.ORDER_ACCESS_DENIED.toForbiddenException();
throw OrderErrorCode.ORDER_TIMEOUT.toDomainException();

// 分布式锁（Supplier，参数为 long 秒）
return lock.tryLock("order:" + orderId, 5L, 30L, () -> orderService.process(orderId));

// 默认参数（wait=3s, lease=30s）
lock.tryLock("user:update:" + userId, () -> userService.update(userId));

// 日志脱敏
log.info("绑定手机号: phone={}", LogMask.phone(phone));
```

## 异步线程池与配置项

`@Bean("taskExecutor")` 由 `AsyncConfig`（`@AutoConfiguration(before = TaskExecutionAutoConfiguration.class)`）注册，并自动挂载 `EagleContextPropagatingTaskDecorator` 透传 MDC、`PressureTestContext` 灰度标记与 Micrometer/OpenTelemetry 上下文：

- **`spring.threads.virtual.enabled=false`（默认）**：平台线程池 `ThreadPoolTaskExecutor`（core = CPU 核心数、max = CPU × 2、queueCapacity = 200、`CallerRunsPolicy` 背压、优雅关闭 `await-termination-seconds=30`）。
- **`spring.threads.virtual.enabled=true`**：虚拟线程执行器 `SimpleAsyncTaskExecutor`；**开启虚拟线程前务必将 `eagle.async.concurrency-limit` 设为正数**（默认 `-1` 不限并发，避免无背压打爆下游）。

| key | 类型 | 默认 | 说明 |
|---|---|---|---|
| `eagle.async.thread-name-prefix` | String | `"eagle-async-"` | 异步线程名前缀 |
| `eagle.async.concurrency-limit` | int | `-1` | 虚拟线程模式并发上限（`-1` 无限制；开虚拟线程时需设正数） |
| `eagle.async.await-termination-seconds` | int | `30` | 优雅关闭等待时长（秒） |
| `eagle.lock.type` | enum | `REDIS` | 锁实现：`REDIS` / `MQ` |
| `eagle.lock.granularity` | enum | `PER_KEY` | MQ 模式锁粒度：`PER_KEY` / `SHARED_TOPIC` |
| `eagle.lock.topic-prefix` | String | `"eagle-lock-"` | MQ `PER_KEY` 模式 topic 前缀 |
| `eagle.lock.shared-topic` | String | `"eagle-lock-shared"` | MQ `SHARED_TOPIC` 模式共用 topic |
| `eagle.lock.invisible-duration-seconds` | int | `30` | MQ 锁不可见时长（秒） |
| `eagle.lock.consumer-group` | String | `"eagle-lock-consumer"` | MQ 锁消费者组 |
| `eagle.lock.keys` | List\<String\> | `[]` | MQ 锁需要管理的 `lockKey` 列表 |
| `eagle.lock.auto-init-token` | boolean | `false` | 启动时自动发布 token（生产建议 `false`） |
| `eagle.lock.poll-interval-seconds` | int | `1` | MQ 锁轮询超时（秒） |

## 常见错误

- ❌ JPA 实体加 `@Data` / `@Builder` → ✅ `@Getter` + `@NoArgsConstructor(access = AccessLevel.PROTECTED)`（`checkstyleMain` 拦截）
- ❌ 应用服务手动调 `publishEvent` → ✅ 聚合根 `registerEvent()` + Spring Data 自动收集
- ❌ 直接抛 `IllegalArgumentException` → ✅ `errorCode.toXxxException()`
- ❌ 资源不存在或越权一律 `toDomainException()` → ✅ 资源不存在用 `toNotFoundException()`（404），越权用 `toForbiddenException()`（403）
- ❌ 自定义新 `Exception` 子类 → ✅ 统一复用 5 类 `AppException` 子类
- ❌ `DistributedLock` 传 `Duration` → ✅ 传 `long` 秒
- ❌ 引用 Bean 名 `eagleTaskExecutor` → ✅ 实际名为 `taskExecutor`
- ❌ 字段写 `createdAt/updatedAt` → ✅ `createTime/updateTime`

## 关联规则

- `.agents/rules/00-core.md` — 基类、时间、金额与测试规则
- `.agents/rules/02-architecture.md` — DDD 分层与 Modulith 边界
- `.agents/rules/03-api-error.md` — 异常体系与无包装响应
- `.agents/rules/04-data.md` — 事件与事务边界
