# eagle-amqp-starter — RabbitMQ 领域事件发布 / 死信处理

## 何时使用

- 跨模块 / 跨服务的领域事件发布
- `AmqpMessageDispatcher` 按投递在 MDC 设置 `event.id`，退出时还原原上下文。重试沿用原业务事件 ID，生产方在请求线程记录关联。禁止把事件、用户或租户 ID 用作指标标签。
- 死信兜底处理 + 告警（`AbstractDlqListener` + `AlertService`）

## 何时不要使用

- 同模块事件 → Spring `ApplicationEvent`
- 强一致性 RPC → `RestClient` / `@HttpExchange`
- 延迟消息 / 顺序消息 / MQ 分布式锁 → 现网未提供对应封装；分布式锁用 `eagle-redis-starter` 的 `DistributedLock`

## 依赖与启用

```gradle
implementation 'com.eagle:eagle-amqp-starter'
```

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
    exchange-prefix: dev_          # exchange 名的环境前缀，跨环境共享 topic（如 eagle_auth_events）留空
    publisher-confirm-timeout: 5s  # publish() 等待 broker confirm / return 的超时
    # 不要依赖 consumer-group 默认值；每个 AbstractAmqpListener 必须覆盖 getConsumerGroup()，
    # 仍用 eagle_default 或两个主消费者绑同一 queue 会启动失败
```

⚠️ 此 starter **不**使用 `@RabbitListener` 注解——队列名是运行时由 `getTopic()` 推导的，编译期常量注解表达不了。改走框架扩展点：`AmqpListenerRegistrar` 实现 `RabbitListenerConfigurer`，把每个 listener 注册成 `SimpleRabbitListenerEndpoint`，容器由 Boot 的 `SimpleRabbitListenerContainerFactoryConfigurer` 创建。

⚠️ **不要改回手动 `new DirectMessageListenerContainer(...)`** —— 那会绕开 Boot 的装配路径，让 `spring.rabbitmq.listener.*` 整片配置静默失效（配了不生效、也不报错）。

## 核心 API

| 类 / 接口 | 用途 |
|---|---|
| `RequiresSubscriber` | 注册、注销等 E1 集成事件在生产方实现此标记。单体没有匹配的主消费者时抛出 `PUBLISH_FAILED`，交由 Outbox 重试。死信监听器不计入匹配。RabbitMQ 继续使用 mandatory 和 confirm，最终业务效果需单独核对 |
| `DomainEventPublisher` | 发布抽象，只有两个重载：`publish(topic, event)` 与 `publish(topic, routingKey, event)` |
| `RabbitDomainEventPublisher` | 默认实现，直接用 Jackson 3 的 `tools.jackson.databind.ObjectMapper` 序列化为 JSON bytes 发送并等待 broker confirm |
| `AmqpMessageDispatcher` | 消费侧消息反序列化与分发器，供注册的监听器端点调用 |
| `AbstractAmqpListener<T extends BaseEvent>` | 消费者基类，实现 `getTopic() / getEventClass() / handle(T event)` 并覆盖 `getConsumerGroup()`（**禁止**加 `@RequiredArgsConstructor`，须手写构造器 `super(props)`） |
| `AbstractDlqListener<T>` | 死信消费者，实现 `getOriginalTopic() / getOriginalConsumerGroup() / getEventClass() / handleDeadLetter(T, totalAttempts)` |
| `ExchangeNaming` | 拓扑命名工具：`exchange()` / `queue()` / `deadLetterExchange()` / `deadLetterQueue()` / `MATCH_ALL_ROUTING_KEY`（`"#"`） |
| `AmqpListenerRegistrar` | `RabbitListenerConfigurer`，启动期遍历所有 `AbstractAmqpListener` / `AbstractDlqListener` bean 声明拓扑并注册 endpoint |
| `EagleRepublishRecoverer` | 继承 `RepublishMessageRecovererWithConfirms`，重试耗尽后投 DLX 并等 confirm；停机回队 |
| `EagleAmqpRetry` | `RabbitListenerRetrySettingsCustomizer`：坏报文 / 强制回队不退避 |
| `PublishConfirmLogger` / `UnroutableMessageLogger` | 发布 confirm nack 与 unroutable return 的观测日志回调 |
| `AmqpErrorCode` | 错误码（16001–16003） |

## 拓扑与路由语义

```text
exchange   {exchangePrefix}{topicName}          TopicExchange, durable
queue      {exchange}.{consumerGroup}           durable，每个消费者独立 queue（同 exchange 多消费者各收全量）
DLX        {exchange}.dlx                       TopicExchange
DLQ        {queue}.dlq                          主 queue 声明 x-dead-letter-exchange/routing-key 指向它
```

- ⚠️ **AMQP routing key 通配符**：`getRoutingKey()` 默认值是 `ExchangeNaming.MATCH_ALL_ROUTING_KEY`（即 `"#"`，匹配零或多个词），**不是** `"*"`（AMQP 中 `"*"` 只匹配恰好一个词）。按事件类型分流时显式覆盖 `getRoutingKey()` 返回具体键，如 `"account.registered"`。
- ⚠️ **每个消费者必须显式覆盖 `getConsumerGroup()`** 返回唯一值。启动期校验：仍用 `eagle_default` 或两个主消费者解析出同一 queue 名会直接启动失败。

## 最小示例

```java
// 1) 领域事件发布：推荐使用 Spring Modulith Outbox 桥接（如 eagle-auth-service）
//    聚合根通过 registerEvent(...) 发出 @Externalized 事件 → 同事务写入 outbox_record →
//    @OutboxHandler 使用持久化的事件 ID 投递到 RabbitMQ，失败重抛，由 Namastack 退避重试，
//    严禁在 @OutboxHandler 中对特定消费方加点对点 HTTP 兜底（以免提前标为完成导致其他订阅方丢消息）。
//    弱实时观测事件若需 @Async("taskExecutor") 发送，须在请求主线程先提取 ThreadLocal 上下文。
@Component
@RequiredArgsConstructor
class AuthIntegrationEventPublisher {

    private final DomainEventPublisher eventPublisher;

    @OutboxHandler(id = "auth.account.registered")
    void on(AccountRegisteredDomainEvent event) {
        // 姓名仅供建档使用，专用消费及死信独立绑定，不双发、不回落。旧载荷无姓名时保留原交换机。
        String topic = event.name() == null ? "eagle_auth_events" : "eagle_system_profiles";
        eventPublisher.publish(topic, "account.registered",
                new AccountRegisteredIntegrationEvent(...));
    }
}

// 2) 消费者（继承 AbstractAmqpListener，禁止 @RequiredArgsConstructor，必须手写构造器 super(props)）
@Component
public class OrderCreatedConsumer extends AbstractAmqpListener<OrderCreatedMessage> {

    static final String CONSUMER_GROUP = "stock-service-order-created";

    private final StockApplicationService stockService;

    public OrderCreatedConsumer(AmqpProperties props, StockApplicationService stockService) {
        super(props);
        this.stockService = stockService;
    }

    @Override
    protected String getTopic() {
        return "order_created";
    }

    @Override
    protected Class<OrderCreatedMessage> getEventClass() {
        return OrderCreatedMessage.class;
    }

    @Override
    protected void handle(OrderCreatedMessage event) {
        // 务必幂等！用 event.getEventId() 去重
        stockService.lockStock(event.getOrderId(), event.getItems());
    }

    @Override
    protected String getConsumerGroup() {
        return CONSUMER_GROUP;
    }
}

// 3) 死信（继承 AbstractDlqListener，构造器须 super(props)）
@Component
public class OrderCreatedDlqListener extends AbstractDlqListener<OrderCreatedMessage> {

    private final AlertService alertService;

    public OrderCreatedDlqListener(AmqpProperties props, AlertService alertService) {
        super(props);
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
        // 告警并持久化到 dead_letter 表等待排查/重放
        alertService.send(...);
    }
}
```

## 新增消息通道的生产装配检查

每条主消费和死信通道都要在 `deploy/verification/catalog.py` 的 `ROUTES`、`docs/architecture/verification/P1-inventory.md` 以及 System 的 `ProductionMessageRoutesTest` 登记。相同事件类型走不同交换机时分别登记，不能按消息类或消费组合并。

- 保持无条件组件扫描。生产装配测试设置 `prod`，仅替换外部依赖，实际扫描监听器，核对消息类、带前缀的交换机、路由键、带消费组的队列和对应 DLQ。不要在测试中直接注册消费者或死信监听器。
- 新增的每条通道应配套四个反例。分别注释主消费者和死信监听器的组件注解，再分别仅对 `local` 启用，确认静态检查及生产装配检查均拒绝。原工程与换名导出工程都要在隔离副本中验证，不能改动真实工作区的生产源文件。恢复后重新执行 `python3 -B deploy/verification/catalog.py` 和 System 的 `test --tests '*ProductionMessageRoutesTest'`。
- 站内信同租户的一个键仅对应一份投递意图，收件人、分类、标题或正文变化都要换键。批量投递为每个收件人生成稳定独立的键，保留来源事件 ID。不得在日志和告警中输出业务键和信件内容。

## 重试、DLQ 与跨服务契约同步

- **消费端重试**：由 Boot 容器工厂按 `spring.rabbitmq.listener.simple.retry.*` 构建 retry advice（默认重试 3 次，含首次共 4 次），耗尽后由 `EagleRepublishRecoverer` 投递到 DLX（`x-eagle-attempts` header 记录总次数）。
- **损坏死信**包含解析失败，以及多租户模式中正文或回落请求头的租户标识非法。主队列拒绝并转入 DLQ，合法无租户事件继续按全局事件处理。接收服务实现 `MalformedMessageStore`。按队列和原始字节的 SHA-256 去重，独立事务提交成功才 ACK。失败后等待 1、2 秒，第三次失败发出 `mq-dlq` 告警、停止该队列监听并保留投递。修复存储后重启受影响实例。禁止记录源报文、解析异常正文或含敏感字段的告警。System 使用 `sys_amqp_quarantine`，按受控工单核对原事件并从源服务重放。
- **主队列反序列化失败不退避**：`AmqpRejectAndDontRequeueException` 经 `EagleAmqpRetry` 穿透 cause 链直接进 recoverer → DLQ。
- **DLQ 声明不带 arguments**：保留策略（`x-message-ttl` / `x-max-length`）由 broker 侧 policy 承担（见根目录 `docs/rabbitmq-dlq-policy.md`），不要在队列声明加 arguments，避免重声明参数不一致引发 `406 PRECONDITION_FAILED`。
- **跨服务集成事件契约**：修改集成事件字段后，消费方声明自己的 `XxxMessage`（不 import 生产方事件类），并运行 `./gradlew :eagle-services:eagle-auth-service:updateEventContracts` 同步 `docs/contracts/*.json`，跑通 auth / system 两侧 `IntegrationEventContractTest`。

## 配置项

`eagle.amqp.*` 只管拓扑命名与 confirm 超时，消费/发送重试行为走 Spring Boot 原生键（由 `EagleAmqpDefaultsEnvironmentPostProcessor` 提供最低优先级默认值）：

| key | 类型 / 默认 | 说明 |
|---|---|---|
| `eagle.amqp.exchange-prefix` | String / `""` | exchange 名环境前缀 |
| `eagle.amqp.consumer-group` | String / `"eagle_default"` | 占位默认值；主消费者未覆盖会启动失败 |
| `eagle.amqp.publisher-confirm-timeout` | Duration / `5s` | `publish()` 等 confirm / return 的超时 |
| `spring.rabbitmq.listener.simple.prefetch` | `32` | `basic.qos` 预取数量 |
| `spring.rabbitmq.listener.simple.retry.enabled` | `true` | 开启消费端重试（Boot 原生默认 `false`） |
| `spring.rabbitmq.listener.simple.retry.max-retries` | `3` | 重试次数（不含首次），耗尽后进 DLQ |
| `spring.rabbitmq.listener.simple.retry.initial-interval` | `1s` | 首次重试退避时长 |
| `spring.rabbitmq.listener.simple.retry.max-interval` | `30s` | 退避时长上限 |
| `spring.rabbitmq.listener.simple.retry.multiplier` | `2.0` | 退避倍率 |
| `spring.rabbitmq.listener.simple.default-requeue-rejected` | `false` | 拒绝消息默认不无限回队 |
| `spring.rabbitmq.template.retry.enabled` | `true` | 发布遇连接断开时按官方 retry 重试 |
| `spring.rabbitmq.template.retry.max-retries` | `2` | 发布重试次数（不含首次） |

## 常见错误

- ❌ `@RabbitListener` 注解 → ✅ **不用注解**，继承 `AbstractAmqpListener` 并覆盖 `getConsumerGroup()`
- ❌ Listener 子类加 `@RequiredArgsConstructor` → ✅ **禁用**，必须手写构造器显式 `super(amqpProperties)`
- ❌ `getRoutingKey()` 返回 `"*"` → ✅ AMQP 全量通配符是 `"#"`（`ExchangeNaming.MATCH_ALL_ROUTING_KEY`）
- ❌ 用 `MsgId` 做幂等 → ✅ 用 `BaseEvent.eventId`
- ❌ 给 DLQ 声明加 `ttl()` / `maxLength()` 等 arguments → ✅ 保留策略走 broker policy
- ❌ 消息体放敏感字段 → ✅ 仅传 ID；消费端自行声明 `XxxMessage`

## 关联参考

- `references/outbox.md` — 事务发件箱（Spring Modulith + Namastack Outbox）外发配置
- `references/conventions.md` — 底座通用规范、DDD 分层、工程门禁与高频踩坑速查
