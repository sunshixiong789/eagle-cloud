# eagle-outbox-starter — 事务发件箱（Namastack JDBC Outbox）

`eagle-outbox-starter` 基于 **Spring Modulith 2.2 + Namastack JDBC Outbox 1.10.1**，把「业务写库」和「发送跨服务消息 / 外部通知」放进同一个本地数据库事务，解决**数据库提交成功但 MQ 发送失败（丢消息）**或**MQ 发送成功但数据库回滚（发假消息）**的问题。

---

## 何时使用

- 业务数据落库的同时，需要**可靠地**通知下游服务（如发送 RabbitMQ 集成事件、调用外部 Webhook / 内部同步接口）。
- 希望在业务事务提交后异步投递，且下游短暂不可用时能够**自动退避重试**，同一业务实体（如同一账号、同一订单）的事件需要**按顺序投递**。

## 何时不要使用

- **同进程 / 同模块内事件**：使用 Spring `ApplicationEvent` + `@TransactionalEventListener(phase = AFTER_COMMIT)`（若需持久化本地监听登记，配合 `spring-modulith-starter-jdbc`）。
- **强一致性同步查询 / 即时校验**：使用 `eagle-restclient-starter`（`RestClient` + `@HttpExchange`）。
- **普通无事务状态的 MQ 消费**：消费端只需引入 `eagle-amqp-starter`（如 `eagle-system-service`），无需引入 `eagle-outbox-starter`。

---

## 工作原理

```text
┌─────────────────────────── 本地数据库事务 ───────────────────────────┐
│ 1. 聚合根执行业务逻辑并调用 registerEvent(event)                     │
│ 2. Repository.save(aggregate) 提交前，Spring Modulith 自动拦截       │
│    带 @Externalized 的事件，通过 Namastack 写入同一张库的 outbox_record │
│    （若业务异常回滚，outbox_record 也会一起回滚，不会发出幽灵消息）   │
└──────────────────────────────────┬──────────────────────────────────┘
                                   ▼（事务提交后）
┌─────────────────────────── 后台调度与重试 ───────────────────────────┐
│ 3. OutboxProcessingScheduler 按分区认领 status='NEW' 的记录          │
│ 4. 调用匹配的 @OutboxHandler(id = "...")                              │
│    ├─ 成功返回 ─────────────────────────► 标记为 COMPLETED            │
│    └─ 抛出异常 ─► 按 namastack.outbox.retry.* 退避重试                │
│                   └─ 超过 max-retries ──► 标记为 FAILED（人工介入）   │
└──────────────────────────────────┬──────────────────────────────────┘
                                   ▼
┌─────────────────────────── 保留期清理与监控 ─────────────────────────┐
│ 5. OutboxMaintenance 定时分批清理超过保留期的 COMPLETED 记录          │
│ 6. 暴露 eagle.outbox.oldest.pending / retention.purged 等指标        │
└─────────────────────────────────────────────────────────────────────┘
```

---

## 快速接入（5 步上手）

### 第 1 步：添加依赖

`eagle-outbox-starter` 依赖服务自己的关系型 `DataSource` 和 `PlatformTransactionManager`（通常来自 `eagle-data-jpa-starter` 或 `spring-boot-starter-jdbc`）。若通过 Outbox 发 RabbitMQ，同时引入 `eagle-amqp-starter`：

```gradle
dependencies {
    implementation project(':eagle-starter:eagle-data-jpa-starter')
    implementation project(':eagle-starter:eagle-outbox-starter')
    implementation project(':eagle-starter:eagle-amqp-starter')

    // 可选：如果同一服务里还使用了 @ApplicationModuleListener 本地事件持久化登记表（event_publication）
    // implementation 'org.springframework.modulith:spring-modulith-starter-jdbc'
}
```

> 使用项目脚手架创建服务时，传入 `-Pfeatures=outbox,amqp` 会自动引入 `jpa + outbox + amqp`。

### 第 2 步：配置数据库迁移（Flyway）

Starter **默认关闭运行时自动建表**，所有表结构交由 Flyway 管理，需要创建 3 张表：
- `outbox_record`：发件箱事件记录（载荷、状态、排序键、重试时间、失败原因等）
- `outbox_instance`：集群实例心跳登记表
- `outbox_partition`：分区协调表（保证多实例不重复消费同一条记录）

按服务使用的数据库二选一：

- **PostgreSQL 16（Eagle 服务主力库）**：
  将 `classpath:db/outbox/postgresql` 加入 `spring.flyway.locations`（保留服务原有迁移路径）：
  ```yaml
  spring:
    flyway:
      locations:
        - classpath:db/migration
        - classpath:db/outbox/postgresql
  ```
  如果版本号 `V202612030001` 与服务已有迁移冲突，可将 [PostgreSQL 脚本](src/main/resources/db/outbox/postgresql/V202612030001__create_namastack_outbox.sql) 复制到服务的 `db/migration/` 并重命名为下一条时间戳版本。

- **MySQL 8.4**：
  服务需接入 `com.mysql:mysql-connector-j` 与 `org.flywaydb:flyway-mysql`，在 `spring.flyway.locations` 加入 `classpath:db/outbox/mysql`（版本号冲突时复制 [MySQL 脚本](src/main/resources/db/outbox/mysql/V202612030001__create_namastack_outbox.sql)）。JDBC URL 须带时区参数：
  ```text
  jdbc:mysql://host:3306/db?connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true
  ```

### 第 3 步：配置 `application.yml`

引入本 Starter 后，`EagleOutboxDefaults` 已自动设置基础默认值，**无需重复配置**。业务服务通常只需按需配置重试策略与保留周期：

```yaml
namastack:
  outbox:
    retry:
      policy: exponential    # 退避策略：fixed / linear / exponential（默认 exponential）
      max-retries: 8         # 最大重试次数（不含首次；默认 3，生产推荐 5~8）
      exponential:
        initial-delay: 2s    # 首次重试等待
        multiplier: 2.0      # 倍率
        max-delay: 1m        # 单次退避上限

eagle:
  outbox:
    retention:
      completed-age: 7d      # 成功记录保留 7 天（默认 7d）
      batch-size: 1000       # 每批认领并删除条数（默认 1000）
      interval: 1m           # 清理任务执行间隔（默认 1m）
```

### 第 4 步：定义 `@Externalized` 领域事件并在聚合根中注册

两个关键注意点：
1. **指定排序键（`record_key`）**：`@Externalized("目标::#{SpEL}")` 中 `::` 后面的部分会作为 `record_key`。**同一聚合根的不同事件应共享同一个排序键**（例如 `order-1001`），保证创建、支付、取消按顺序投递。
2. **固化事件身份（`eventId` / `occurredOn`）**：必须在**业务事务内**创建好 `eventId` 和 `occurredOn` 并写入事件载荷。如果等到 `@OutboxHandler` 投递时再 `new`，每次重试都会生成新的 `eventId`，消费端就无法做幂等去重。

```java
// 1) 事件身份（放在领域事件载荷中随业务事务一起持久化到 outbox_record.payload）
public record OrderEventIdentity(String eventId, LocalDateTime occurredOn) {
    public static OrderEventIdentity create() {
        return new OrderEventIdentity(UuidCreator.getTimeOrderedEpoch().toString(), LocalDateTime.now());
    }
}

// 2) 带 @Externalized 的领域事件（放在 domain/event 包）
@Externalized("eagle_order_events::#{'order-' + #this.orderId()}")
public record OrderPaidEvent(
        Long orderId,
        BigDecimal amount,
        OrderEventIdentity identity
) {
    public OrderPaidEvent(Long orderId, BigDecimal amount) {
        this(orderId, amount, OrderEventIdentity.create());
    }
}

// 3) 聚合根内部发出事件，应用服务只做 save（在同一个 @Transactional 内）
public void markPaid() {
    this.status = OrderStatus.PAID;
    registerEvent(new OrderPaidEvent(getId(), this.amount));
}
```

### 第 5 步：编写 `@OutboxHandler` 外发处理器

在 `infrastructure/event/` 包下声明处理器 Bean：

- **`id` 必须全局唯一且稳定**：`outbox_record.handler_id` 会持久化到数据库，升级版本时不要随意改名，否则历史未完成记录会找不到处理器。
- **透传持久化身份**：把领域事件里的 `identity.eventId()` 与 `identity.occurredOn()` 赋给对外的集成事件（`BaseEvent`），再调用 `DomainEventPublisher.publish(...)`。
- **失败必须抛出异常**：不要在 `@OutboxHandler` 内 `try-catch` 后吞掉异常，否则 Outbox 会误以为投递成功并标记为 `COMPLETED`。
- **禁止点对点 HTTP 兜底**。发布失败必须重抛，交由 Outbox 重试。

```java
@Slf4j
@Component
@RequiredArgsConstructor
public class OrderIntegrationEventPublisher {

    private static final String TOPIC = "eagle_order_events";

    private final DomainEventPublisher publisher;

    @OutboxHandler(id = "order.paid")
    public void onOrderPaid(OrderPaidEvent event) {
        var integration = new OrderPaidIntegrationEvent(event.orderId(), event.amount());
        // 关键：沿用落库时的事件 ID 与发生时间，确保重试时对消费端幂等
        integration.setEventId(event.identity().eventId());
        integration.setOccurredOn(event.identity().occurredOn());

        try {
            publisher.publish(TOPIC, "order.paid", integration);
        } catch (RuntimeException ex) {
            log.error("AMQP publish failed for order.paid, orderId={} — retaining in outbox for retry",
                    event.orderId(), ex);
            throw ex; // 必须重抛，交由 Namastack 按退避策略重试
        }
    }
}
```

> 参考仓库现成实现：[AuthIntegrationEventPublisher.java](../../eagle-services/eagle-auth-service/src/main/java/com/eagle/auth/core/infrastructure/event/AuthIntegrationEventPublisher.java)。

---

## 顺序性、并发与运行模式

1. **按 `record_key` 保序、不同键并发**：Namastack 默认开启 `namastack.outbox.processing.stop-on-first-failure=true`。当某个 `record_key`（如 `order-1001`）的早期记录处于 `NEW`（退避等待中）或 `FAILED`（重试耗尽）时，同键的后续事件会暂停等待，直到前序记录变成 `COMPLETED`；其他 `order-*` 不受影响。
2. **多实例防重**：Namastack 启动时会通过 `outbox_instance` 心跳与 `outbox_partition` 分区分配机制，把哈希分区自动均衡到当前存活的各个应用实例上，同一时间一个分区只由一个实例处理。
3. **运行模式边界**：本 Starter 提供的 `OutboxMaintenance`（保留期清理与延迟指标）面向 Namastack 默认的 `SINGLE` 单运行时模式（`namastack.outbox.mode=single`）。
4. **消费端仍需幂等**：Outbox 提供的是**至少一次（At-Least-Once）**投递语义（例如投递成功但提交 `COMPLETED` 前实例宕机，重启后会重投），消费端必须基于 `BaseEvent.eventId` 做幂等去重。

---

## 记录保留清理、监控与告警

### 自动清理机制（`OutboxMaintenance`）
- 默认每 `1m`（`eagle.outbox.retention.interval`）触发一次，只删除 `status = 'COMPLETED'` 且 `completed_at < now - completedAge`（默认 7 天）的记录；`NEW` 与 `FAILED` 记录永久保留供恢复与排查。
- 每批使用独立短事务认领并删除最多 `batch-size`（默认 1,000）条，自动跳过被其他实例锁定的行。
- 若存在历史积压（单批删满 `batch-size`），单轮最多连续执行 **100 批**（默认最多 10 万条/轮），在不产生长事务锁的前提下快速追平写入速率。
- 根据 JDBC 数据源产品名自动适配方言（PostgreSQL / MySQL / MariaDB 使用 `LIMIT ... FOR UPDATE SKIP LOCKED`，H2 测试库自动回退 `LIMIT ... FOR UPDATE`，并兼容 Oracle 与 SQL Server）。

### 暴露指标与 Prometheus 告警

Starter 与 Namastack 共同暴露以下关键指标（通过 `/actuator/prometheus` 采集）：

| 指标名 | 来源 | 说明 |
|---|---|---|
| `eagle.outbox.oldest.pending` | `OutboxMaintenance` | 当前所有 `NEW` 记录中最老一条的等待秒数（库空为 `0`，DB 异常返回 `NaN`） |
| `eagle.outbox.last.success` | `OutboxMaintenance` | 最后一次读库成功的 Unix 秒，启动后尚未成功为 0 |
| `eagle.outbox.sample.failures` | `OutboxMaintenance` | 采样异常累计次数，失败不推进成功时间 |
| `eagle.outbox.retention.purged` | `OutboxMaintenance` | 保留期清理累计删除的已完成记录数（`FunctionCounter`） |
| `outbox_records{outbox_record_status=...}` | Namastack Observability | 各状态记录总数（`new` / `failed` / `completed`） |

> **大表抓取提示**：`outbox_records` 会在每次 Prometheus 抓取时对各状态执行 `SELECT COUNT(*)`，且集群内每个实例都会执行。高吞吐服务建议合理调小 `eagle.outbox.retention.completed-age`（如 `3d` 或 `7d`），避免已完成表过大增加数据库统计开销。

将项目告警规则 [eagle-outbox.rules.yml](../../config/prometheus/eagle-outbox.rules.yml) 加入 Prometheus `rule_files`：

| 告警 | 触发条件 | 建议处置 |
|---|---|---|
| `EagleOutboxSamplingStale` | 任一副本样本缺失、无效或成功时间已过去 45 秒，持续 30 秒 | 检查目标、数据库、采样失败计数和时钟。抓取周期默认 15 秒，保留 job、instance 及 installation、service 标签，多套安装必须分开标记。 |
| `EagleOutboxDeliveryDelayed` | 同一安装和服务有效样本最大等待超过 300 秒持续 2 分钟，全部未知时保留既有告警 | 检查 RabbitMQ 连接、exchange/binding 是否正常，是否存在同 `record_key` 的早期 `FAILED` 记录卡住后续事件，或处理线程是否阻塞。 |
| `EagleOutboxDeliveryFailed` | `outbox_records{outbox_record_status="failed"} > 0` 持续 1 分钟 | 按 `handler_id`、`record_key` 和 `failure_reason` 定位失败原因；核对下游业务状态并修复故障后，使用下方运维 SQL 重试原记录。 |

---

## 故障排查与手工重放

### 1. 排查失败与阻塞记录

```sql
-- 查看当前耗尽重试的记录
SELECT id, handler_id, record_key, failure_count, failure_reason, created_at
FROM outbox_record
WHERE status = 'FAILED'
ORDER BY created_at ASC;

-- 查看某业务键上待投递与失败记录（排查是否被早期失败阻塞）
SELECT id, status, handler_id, failure_count, next_retry_at, created_at
FROM outbox_record
WHERE record_key = 'order-1001'
ORDER BY created_at ASC;
```

### 2. 修复故障后重放 `FAILED` 记录

确认下游故障已修复后，在所属服务库执行 [retry_failed.sql](src/main/resources/db/outbox/operations/retry_failed.sql) 并绑定目标记录 `id`（若使用自定义表前缀/表名，替换其中的 `outbox_record`）：

```sql
UPDATE outbox_record
SET status = 'NEW', failure_count = 0, failure_reason = NULL, next_retry_at = CURRENT_TIMESTAMP
WHERE id = ? AND status = 'FAILED';
```

- 返回受影响行数为 `1`：表示已重新交回 Outbox 引擎立即调度，原 `payload`、`record_key` 和载荷内 `eventId` 保持不变。
- 返回 `0`：表示记录不存在或当前状态不是 `FAILED`（可能已被处理或被其他运维人员重放）。

---

## 配置项总览

### Starter 保留期配置（`eagle.outbox.retention.*`）

| key | 类型 | 默认值 | 说明 |
|---|---|---|---|
| `eagle.outbox.retention.completed-age` | Duration | `7d` | 已完成记录保留时长（必须 > 0） |
| `eagle.outbox.retention.batch-size` | int | `1000` | 单批认领与删除的最大记录数（必须 >= 1） |
| `eagle.outbox.retention.interval` | Duration | `1m` | 清理调度间隔与启动后首次延迟（必须 > 0） |

### Starter 注入的最低优先级默认值（`EagleOutboxDefaults`）

以下键由 `EagleOutboxDefaults` 通过 `META-INF/spring.factories` 追加在 `PropertySource` 末尾，任意 `application*.yml` 或环境变量均可覆盖：

| key | Starter 默认值 | 说明 |
|---|---|---|
| `spring.modulith.events.externalization.mode` | `outbox` | 启用 Spring Modulith 的 Namastack Outbox 外发模式 |
| `spring.modulith.events.jdbc.schema-initialization.enabled` | `false` | 禁用 Modulith JDBC 自动建表，交由 Flyway 管理 |
| `namastack.outbox.jdbc.schema-initialization.enabled` | `false` | 禁用 Namastack JDBC 自动建表，交由 Flyway 管理 |

### 常用 Namastack 原生配置（`namastack.outbox.*`）

| key | 默认值 | 说明 |
|---|---|---|
| `namastack.outbox.polling.trigger` | `fixed` | 轮询策略：`fixed`（固定间隔）或 `adaptive`（自适应间隔） |
| `namastack.outbox.polling.fixed.interval` | `2s` | `fixed` 模式轮询间隔 |
| `namastack.outbox.polling.batch-size` | `10` | 每次轮询拉取的 `record_key` 批大小 |
| `namastack.outbox.retry.policy` | `exponential` | 重试退避策略：`fixed` / `linear` / `exponential` |
| `namastack.outbox.retry.max-retries` | `3` | 最大重试次数（不含首次） |
| `namastack.outbox.processing.stop-on-first-failure` | `true` | 同一 `record_key` 前一条未完成时暂停后续记录 |
| `namastack.outbox.jdbc.table-prefix` | `""` | 自定义表名前缀（自定义后需同步修改 Flyway DDL 与运维 SQL） |

---

## 常见错误

- ❌ **在 `@OutboxHandler` 里捕获异常后不重抛** → ✅ 必须重抛异常，否则 Namastack 会认为投递成功并标记 `COMPLETED`，消息静默丢失。
- ❌ **等到 `@OutboxHandler` 执行时才生成 `eventId`** → ✅ 必须在业务事务构造领域事件时生成并持久化 `eventId`，否则每次重试 ID 都变化，消费方无法幂等。
- ❌ **把 `eagle-outbox-starter` 和 `eagle-amqp-starter` 混用场景搞反** → ✅ 纯 MQ 消费服务（不产生事务发件箱事件）只需引 `eagle-amqp-starter`；需在本地事务里可靠发 MQ 的服务才同时引入两者。
- ❌ **未添加 Flyway 迁移就启动服务** → ✅ Starter 默认关闭自动建表，必须引入 `classpath:db/outbox/postgresql`（或 `mysql`）迁移脚本。
- ❌ **修改已发布上线环境的 `@OutboxHandler(id = "...")`** → ✅ `handler_id` 已持久化在库中，改名会导致在途或失败记录找不到处理器；如需变更应保留兼容处理器或先排空/迁移历史记录。

---

## 关联参考

- [eagle-amqp-starter USAGE.md](../eagle-amqp-starter/USAGE.md) — RabbitMQ 发布、消费与 DLQ 指南
- [EagleStarter 集中索引](../../docs/EagleStarter集中索引.md) — 全仓 Starter 选型与依赖矩阵
- `.agents/rules/02-architecture.md` — 领域事件与跨服务集成事件契约
## 归档所有权

独立 Starter 默认使用 DIRECT 定时清理。统一平台设置 `eagle.outbox.retention.mode=managed`，保留指标并停用直接清理。由 Auth 的 `auth_retention_batch` 按审批归档已完成记录，失败记录持续保留。
