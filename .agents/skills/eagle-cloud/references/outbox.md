# eagle-outbox-starter — 事务发件箱（Namastack JDBC Outbox）

`eagle-outbox-starter` 基于 **Spring Modulith 2.2 + Namastack JDBC Outbox 1.10.1**，将本地业务写库与跨服务消息外发绑定在同一数据库事务中，解决提交成功但 MQ 发送失败（丢消息）或 MQ 已发但事务回滚（幽灵消息）的问题。

## 何时使用 / 何时不用

- **使用**：业务落库同时需可靠异步通知下游（发 RabbitMQ 集成事件、调外部 Webhook/内部接口），需要退避重试和同一业务键保序。
- **不用**：同进程同模块事件直接用 Spring `ApplicationEvent` + `@TransactionalEventListener(AFTER_COMMIT)`；强一致同步查询用 `eagle-restclient-starter`；纯 MQ 消费服务（无事务发件箱）只需引 `eagle-amqp-starter`。

## 依赖与 Flyway

```gradle
implementation 'com.eagle:eagle-data-jpa-starter'
implementation 'com.eagle:eagle-outbox-starter'
implementation 'com.eagle:eagle-amqp-starter' // 若外发 RabbitMQ
```

- Starter 通过 `EagleOutboxDefaults` 默认注入 `spring.modulith.events.externalization.mode=outbox` 且**关闭自动建表**（`spring.modulith.events.jdbc.schema-initialization.enabled=false`、`namastack.outbox.jdbc.schema-initialization.enabled=false`）。
- 必须通过 Flyway 创建 `outbox_record` / `outbox_instance` / `outbox_partition` 三张表：
  ```yaml
  spring:
    flyway:
      locations:
        - classpath:db/migration
        - classpath:db/outbox/postgresql   # MySQL 8.4 改为 classpath:db/outbox/mysql
  ```

## 编码规范与关键红线

1. **排序键（`record_key`）**：在领域事件上声明 `@Externalized("topic::#{'order-' + #this.orderId()}")`，同一聚合根的不同事件共享同一 `record_key`，保证按顺序投递（`namastack.outbox.processing.stop-on-first-failure=true`）。
2. **业务事务内固化事件身份**：必须在构造领域事件（随业务事务写入 `outbox_record.payload`）时就生成 `eventId` 与 `occurredOn`，禁止在 `@OutboxHandler` 重试时重新生成，否则消费端无法按 `eventId` 幂等去重。
3. **`@OutboxHandler` 稳定 ID 与异常重抛**：
   - `@OutboxHandler(id = "order.paid")` 中的 `id` 会持久化到 `outbox_record.handler_id`，上线后禁止随意改名。
   - 投递失败**必须重抛异常**，禁止 `try-catch` 后吞掉异常（否则会被误标 `COMPLETED` 导致消息静默丢失）。
   - **禁止点对点 HTTP 兜底**：`@OutboxHandler` 只负责把事件可靠送到 MQ，不得在 MQ 失败时改为直连某个下游的 HTTP 同步接口，以免提前标记 `COMPLETED` 破坏 Pub/Sub 多订阅语义。
4. **消费端仍需幂等**：Outbox 为至少一次（At-Least-Once）投递语义，消费侧仍须基于 `BaseEvent.eventId` 幂等去重。

## 最小示例

```java
// 1) 事件身份（事务内固化）
public record OrderEventIdentity(String eventId, LocalDateTime occurredOn) {
    public static OrderEventIdentity create() {
        return new OrderEventIdentity(UuidCreator.getTimeOrderedEpoch().toString(), LocalDateTime.now());
    }
}

// 2) 带 @Externalized 的领域事件
@Externalized("eagle_order_events::#{'order-' + #this.orderId()}")
public record OrderPaidEvent(Long orderId, BigDecimal amount, OrderEventIdentity identity) {
    public OrderPaidEvent(Long orderId, BigDecimal amount) {
        this(orderId, amount, OrderEventIdentity.create());
    }
}

// 3) Outbox 外发处理器（infrastructure/event/）
@Slf4j
@Component
@RequiredArgsConstructor
public class OrderIntegrationEventPublisher {
    private final DomainEventPublisher publisher;

    @OutboxHandler(id = "order.paid")
    public void onOrderPaid(OrderPaidEvent event) {
        var integration = new OrderPaidIntegrationEvent(event.orderId(), event.amount());
        integration.setEventId(event.identity().eventId());
        integration.setOccurredOn(event.identity().occurredOn());
        publisher.publish("eagle_order_events", "order.paid", integration); // 失败异常须透传重抛
    }
}
```

## 保留期清理、监控与失败重放

- `OutboxMaintenance` 自动分批清理超过 `eagle.outbox.retention.completed-age`（默认 `7d`）的 `COMPLETED` 记录（`batch-size=1000`、`interval=1m`，单轮最多 100 批，`NEW`/`FAILED` 永久保留）。
- 采样失败时 oldest.pending 为 NaN，`eagle.outbox.last.success` 保留最后成功的 Unix 秒，`eagle.outbox.sample.failures` 增长。按 installation、service 区分安装和服务，job、instance 区分副本。任一副本无有效新鲜样本触发 `EagleOutboxSamplingStale`，全体未知时保持已触发的积压与未知的投递失败告警。采集间隔默认 15 秒，样本最长 45 秒。
- 关键指标：`eagle.outbox.oldest.pending`（告警阈值 `> 300s` 持续 2m）、`eagle.outbox.retention.purged`、`outbox_records{outbox_record_status="failed"}`（告警阈值 `> 0` 持续 1m）。
- Auth 的 `MALFORMED_PAYLOAD` 保持 `FAILED` 并阻塞同键后续事件。按运维手册从可信备份恢复原始事件身份，核对载荷摘要和账号主数据，审计重放后核对业务结果。禁止对损坏载荷直接重置状态。
- 下游故障修复后，手工重放 `FAILED` 记录：
  ```sql
  UPDATE outbox_record
  SET status = 'NEW', failure_count = 0, failure_reason = NULL, next_retry_at = CURRENT_TIMESTAMP
  WHERE id = ? AND status = 'FAILED';
  ```

## 关联参考

- 配合 RabbitMQ 外发同时读 `references/amqp.md`
- 通用底座事件与分层约定见 `references/conventions.md`
## 归档所有权

独立 Starter 默认使用 DIRECT 定时清理。统一平台设置 `eagle.outbox.retention.mode=managed`，保留指标并停用直接清理。由 Auth 的 `auth_retention_batch` 按审批归档已完成记录，失败记录持续保留。
