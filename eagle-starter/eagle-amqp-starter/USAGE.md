# eagle-amqp-starter — RabbitMQ 领域事件发布与死信处理

## 何时使用

- 跨模块 / 跨服务的领域集成事件发布与订阅
- 消费失败自动退避重试与死信队列（DLQ）兜底告警 / 人工补偿

## 何时不要使用

- 同模块 / 同进程内事件 → 使用 Spring `ApplicationEvent`
- 强一致性同步 RPC → 使用 `eagle-restclient-starter`（`RestClient` + `@HttpExchange`）
- 需要本地事务与发消息强原子性 → 本平台**无 outbox / 半消息**，采用本地事务内 `registerEvent()` + `@TransactionalEventListener(phase = AFTER_COMMIT)` 调 `publish()`（等待 broker confirm）+ 关键路径 HTTP 降级 + 消费方按 `eventId` 幂等
- 延迟消息 / 顺序消息 / MQ 分布式锁 → 未提供；延迟队列与分布式锁使用 `eagle-redis-starter`

## 依赖与启用

```gradle
implementation project(':eagle-starter:eagle-amqp-starter')
```

> `compileOnly` 依赖：`tools.jackson.core:jackson-databind`（Jackson 3）与 `org.springframework.boot:spring-boot-starter-data-redis`，运行时由消费方按需提供。

```yaml
spring:
  rabbitmq:
    host: ${RABBITMQ_HOST:localhost}
    port: ${RABBITMQ_PORT:5672}
    username: ${RABBITMQ_USERNAME:guest}
    password: ${RABBITMQ_PASSWORD:guest}
    virtual-host: ${RABBITMQ_VHOST:/}
    publisher-confirm-type: correlated
    publisher-returns: true

eagle:
  amqp:
    exchange-prefix: dev_             # exchange 名前缀；跨环境共享 topic（如 eagle_auth_events）留空
    publisher-confirm-timeout: 5s     # publish() 等待 broker confirm / return 超时
```

⚠️ 本 starter **不使用 `@RabbitListener` 注解**——因为 exchange / queue 名在运行时由 `getTopic()` 与 `getConsumerGroup()` 推导。由 `AmqpListenerRegistrar`（实现 `RabbitListenerConfigurer`）在启动期遍历所有 `AbstractAmqpListener` Bean，声明拓扑并向 Spring Boot 的 `SimpleRabbitListenerContainerFactory` 注册 `SimpleRabbitListenerEndpoint`。

## 核心 API

| 类 / 接口 | 用途 |
|---|---|
| `DomainEventPublisher` | 发布抽象，仅提供 `publish(String topic, T event)` 与 `publish(String topic, String routingKey, T event)` |
| `RabbitDomainEventPublisher` | 默认实现，使用注入的 `ObjectMapper` 直接序列化为 JSON bytes（不写 `__TypeId__` 头，跨服务各自声明事件类）；同步等待 `CorrelationData.getFuture()`，nack / 不可路由 / 超时抛 `AmqpErrorCode.PUBLISH_FAILED` |
| `AbstractAmqpListener<T extends BaseEvent>` | 主消费者基类；必须实现 `getTopic()`、`getEventClass()`、`handle(T event)`，且**必须覆盖 `getConsumerGroup()`**；可选覆盖 `getRoutingKey()`（默认 `"#"`）、`onDeserializationFailed(...)` |
| `AbstractDlqListener<T extends BaseEvent>` | 死信消费者基类；必须实现 `getOriginalTopic()`、`getOriginalConsumerGroup()`、`getEventClass()`、`handleDeadLetter(T event, int totalAttempts)`；`ATTEMPTS_HEADER = "x-eagle-attempts"` |
| `ExchangeNaming` | 拓扑命名工具：`exchange()` / `queue()` / `deadLetterExchange()` / `deadLetterQueue()`，常量 `MATCH_ALL_ROUTING_KEY = "#"` |
| `AmqpListenerRegistrar` | 启动期校验唯一消费组并声明 exchange / queue / DLX / DLQ，注册监听 endpoint |
| `EagleRepublishRecoverer` | 继承 `RepublishMessageRecovererWithConfirms`，重试耗尽后带 confirm 投递到 `{receivedExchange}.dlx`（routingKey 为主 `consumerQueue`）；停机 / 中断 / `ImmediateRequeueAmqpException` 时回队不进 DLQ |
| `EagleAmqpRetry` | 通过 `RabbitListenerRetrySettingsCustomizer` 识别 `AmqpRejectAndDontRequeueException` 与 `ImmediateRequeueAmqpException`（穿透 cause 链）并跳过退避 |
| `AmqpErrorCode` | 错误码：`PRODUCER_INIT_FAILED(16001)`、`CONSUMER_INIT_FAILED(16002)`、`PUBLISH_FAILED(16003)` |

## 拓扑与重试 / DLQ 语义

```text
exchange   {exchangePrefix}{topic}                  TopicExchange (durable)
queue      {exchange}.{consumerGroup}               durable，带 x-dead-letter-exchange / x-dead-letter-routing-key
DLX        {exchange}.dlx                           TopicExchange (durable)
DLQ        {queue}.dlq                              durable，声明不带 arguments（保留策略走 broker policy）
```

- **构造器约束**：`AbstractAmqpListener` 与 `AbstractDlqListener` 仅提供带参构造器 `protected ...(AmqpProperties amqpProperties)`，子类**必须手写构造器调用 `super(properties)`**，不能使用 Lombok `@RequiredArgsConstructor`。
- **AOP 代理安全**：子类可安全叠加 `@Transactional`、`@Async` 等 AOP 代理，基类 `final` 方法通过可覆盖实例方法取值，避免代理空壳字段 NPE。
- **DLQ 容器隔离**：主消费者使用 `eagleAmqpListenerContainerFactory`（`defaultRequeueRejected = false` + 退避重试）；DLQ 消费者使用 `eagleAmqpDlqListenerContainerFactory`（清空 `adviceChain`，不重试；DLQ 处理或反序列化失败抛 `ImmediateRequeueAmqpException` 留存消息）。

## 最小示例

```java
// 1) 发布集成事件
@Service
@RequiredArgsConstructor
public class OrderApplicationService {

    private final DomainEventPublisher publisher;

    public void createOrder(...) {
        publisher.publish("order_created", new OrderCreatedIntegrationEvent(...));
    }

    // 带 routingKey 发布（同一 exchange 按事件类型分流）
    public void registerAccount(...) {
        publisher.publish("eagle_auth_events", "account.registered", new AccountRegisteredIntegrationEvent(...));
    }
}

// 2) 主消费者（必须手写构造器并覆盖 getConsumerGroup）
@Component
public class OrderCreatedConsumer extends AbstractAmqpListener<OrderCreatedMessage> {

    static final String CONSUMER_GROUP = "stock_service_order_created";

    private final StockApplicationService stockService;

    public OrderCreatedConsumer(AmqpProperties properties, StockApplicationService stockService) {
        super(properties);
        this.stockService = stockService;
    }

    @Override
    protected String getTopic() {
        return "order_created";
    }

    @Override
    protected String getConsumerGroup() {
        return CONSUMER_GROUP;
    }

    @Override
    protected Class<OrderCreatedMessage> getEventClass() {
        return OrderCreatedMessage.class;
    }

    @Override
    protected void handle(OrderCreatedMessage event) {
        // 务必基于 event.getEventId() 做幂等
        stockService.lockStock(event);
    }
}

// 3) 死信消费者
@Component
public class OrderCreatedDlqListener extends AbstractDlqListener<OrderCreatedMessage> {

    private final AlertService alertService;

    public OrderCreatedDlqListener(AmqpProperties properties, AlertService alertService) {
        super(properties);
        this.alertService = alertService;
    }

    @Override
    protected String getOriginalTopic() {
        return "order_created";
    }

    @Override
    protected String getOriginalConsumerGroup() {
        return OrderCreatedConsumer.CONSUMER_GROUP;
    }

    @Override
    protected Class<OrderCreatedMessage> getEventClass() {
        return OrderCreatedMessage.class;
    }

    @Override
    protected void handleDeadLetter(OrderCreatedMessage event, int totalAttempts) {
        alertService.send(...);
    }
}
```

## 配置项

`eagle.amqp.*` 负责拓扑命名与 confirm 超时：

| key | 类型 | 默认 | 说明 |
|---|---|---|---|
| `eagle.amqp.exchange-prefix` | String | `""` | exchange / queue 名的环境前缀 |
| `eagle.amqp.consumer-group` | String | `eagle_default` | 占位默认值；主消费者未覆盖且使用此值会启动失败 |
| `eagle.amqp.publisher-confirm-timeout` | Duration | `5s` | `publish()` 及 DLQ recoverer 等待 confirm 的超时 |

`EagleAmqpDefaultsEnvironmentPostProcessor`（通过 `META-INF/spring.factories` 注册）在 `PropertySource` 最末尾追加以下 `spring.rabbitmq.*` 默认值（任何显式配置均可覆盖）：

| key | starter 默认 | 说明 |
|---|---|---|
| `spring.rabbitmq.listener.simple.retry.enabled` | `true` | 开启消费退避重试 |
| `spring.rabbitmq.listener.simple.retry.max-retries` | `3` | 最大重试次数（不含首次，共 4 次） |
| `spring.rabbitmq.listener.simple.retry.initial-interval` | `1s` | 首次重试间隔 |
| `spring.rabbitmq.listener.simple.retry.multiplier` | `2.0` | 退避倍率 |
| `spring.rabbitmq.listener.simple.retry.max-interval` | `30s` | 退避间隔上限 |
| `spring.rabbitmq.listener.simple.prefetch` | `32` | `basic.qos` 预取条数 |
| `spring.rabbitmq.template.retry.enabled` | `true` | 开启发布连接异常重试 |
| `spring.rabbitmq.template.retry.max-retries` | `2` | 发布最大重试次数 |
| `spring.rabbitmq.template.retry.initial-interval` | `200ms` | 发布重试间隔 |
| `spring.rabbitmq.template.observation-enabled` | `true` | 开启发布端 Micrometer 观测 |
| `spring.rabbitmq.listener.simple.observation-enabled` | `true` | 开启消费端 Micrometer 观测 |

## 常见错误

- ❌ 使用 `@RabbitListener` 注解 → ✅ 继承 `AbstractAmqpListener` 交由 `AmqpListenerRegistrar` 统一装配
- ❌ 在子类上使用 `@RequiredArgsConstructor` → ✅ 必须手写构造器并显式调用 `super(properties)`
- ❌ 忘记覆盖 `getConsumerGroup()` 或多个主消费者返回同组名 → ✅ 启动校验直接抛出 `CONSUMER_INIT_FAILED`
- ❌ `getRoutingKey()` 沿用 `"*"` 通配全量消息 → ✅ AMQP `"*"` 仅匹配单个单词，全量匹配用默认值 `"#"`
- ❌ 为 DLQ 声明 `x-message-ttl` / `x-max-length` 等队列 arguments → ✅ 保留策略统一走 broker policy（见 [rabbitmq-dlq-policy.md](../../docs/rabbitmq-dlq-policy.md)），否则重声明不一致会触发 `406 PRECONDITION_FAILED`

## 关联规则

- `.agents/rules/02-architecture.md` — 领域事件与跨服务集成事件契约
- `docs/rabbitmq-dlq-policy.md` — RabbitMQ DLQ 保留策略配置
