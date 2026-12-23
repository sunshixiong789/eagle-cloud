# 架构：DDD 分层 + Modulith 边界 + 事件驱动

## 依赖方向

```text
interfaces -> application -> domain <- infrastructure
```

| 层 | 职责 |
|---|---|
| `interfaces` | Controller、request/response DTO（`record`）、Bean Validation、`Request -> Command/Query` 与 `Domain/View -> Response` 映射 |
| `application` | 用例编排、事务边界、应用层 `command` / `dto`（严禁反向依赖 `interfaces`，由 `AbstractLayeredArchitectureTest` 自动拦截） |
| `domain` | 聚合根、子实体、值对象、Repository 接口、领域服务接口、事件、Port |
| `infrastructure` | JPA、远程调用、MQ、缓存、配置、安全、定时任务等适配器 |

实际目录（`eagle-auth-service` / `com.eagle.auth.core`）：

```text
core/
├── interfaces/{controller,dto}/
├── application/{command,dto,service}/
├── domain/{model,repository,service,event,port}/
└── infrastructure/{adapter,cache,config,external,messaging,remote,security}/
```

## 服务与模块实况

**auth 已从模块化单体拆为独立服务**，不再是 `com.eagle.system.auth` 子模块。当前 `@ApplicationModule` 声明：

| 模块 | 所属服务 | allowedDependencies |
|---|---|---|
| `com.eagle.system.base` | eagle-system-service | `{}`（完全隔离，对外提供 `dead-letter` 端口） |
| `com.eagle.system.tenant` | eagle-system-service | `{}`（完全隔离，对外提供 `query`、`command`、`event`、`port`） |
| `com.eagle.system.userrole` | eagle-system-service | `base::dead-letter`、`log::query`、`tenant::query`、`tenant::command`、`tenant::port`（对外提供 `query` 只读统计） |
| `com.eagle.system.operations` | eagle-system-service | `log::query`、`userrole::query` |
| `com.eagle.system.log` | eagle-system-service | `base::dead-letter`（对外提供 `query`） |
| `com.eagle.system.dictionary` | eagle-system-service | `{}`（完全隔离） |
| `com.eagle.system.file` | eagle-system-service | `userrole::query`、`tenant::query` |
| `com.eagle.system.message` | eagle-system-service | `tenant::query`（对外发布 `event`、`announcement-event`） |
| `com.eagle.system.realtime` | eagle-system-service | `message::event`、`message::announcement-event` |
| `com.eagle.auth.core` | **eagle-auth-service** | `{}`（完全隔离） |

成员读取经 `userrole` 自有端口 `MembershipReads` 和 `TenantMembershipReadAdapter` 接入 `tenant::query`。角色初始化器 `RoleDataInitializer` 也使用该端口。成员写协同沿用 `tenant::command` 与反转的 `tenant::port`，保持原事务边界。

由此推出两条：

- **system ↔ auth 是跨服务调用**，走各自业务域内部的 HTTP ACL 客户端（`infrastructure/remote/` + `infrastructure/adapter/`）与集成事件，**不是** `auth::port` 这类 Named Interface
- `base`、`tenant`、`dictionary` 与 `auth.core` 已声明 `{}`，**新增任何跨模块 import 都会让架构测试失败** —— 需要协作就用「上游 OHS + 下游 ACL」、反转 `port` 或走领域事件，不要去放宽反向依赖

## 领域与模块间通信规范（统一决策矩阵）

不要一刀切“全走事件”或“全走 Port”，按**范围 × 协作性质（写/读）**只保留唯一标准路径：

| 场景 | 标准路径 | 核心约束 |
|---|---|---|
| **1. 同模块跨聚合** | 应用服务/领域服务编排 + `registerEvent()` | 聚合间只存 ID；本地缓存失效、通知等副作用在 `@TransactionalEventListener(AFTER_COMMIT)` 执行，纯 Redis/非 DB 监听器**禁标** `@Transactional` |
| **2. 同服务跨模块同步读** | **上游 OHS（`query`）+ 下游 ACL** | 上游（核心域/横切模块）通过 `@NamedInterface("query")` / `"dead-letter"` 暴露最小**纯只读**契约（严禁混入状态变更）；下游在自身 `domain/port/` 定义接口并在 `infrastructure/adapter/` 做防腐翻译。**禁核心域/`base` 反向依赖边缘域**，**禁将上游 DTO 透传为下游 Controller 响应** |
| **3. 同服务跨模块同事务协同写（受控例外）** | **显式 `@NamedInterface("command")` 或反转 `@NamedInterface("port")`** | 仅适用于同服务核心域之间必须保证强一致原子提交的生命周期协同（如 `userrole` 经 `tenant::command` 同步/分配权威成员角色 `TenantMember`，`tenant` 经 `tenant::port` 在新建租户同一事务内预置默认角色与校验角色合法性）。必须与 `query` 彻底分离以在依赖图中显式表达写耦合，禁止扩散至边缘业务模块 |
| **4. 同服务跨模块异步通知** | **领域事件（`@NamedInterface("event")`）** | 发布方通过 `registerEvent()` 发出事件（提供语义便捷方法避免泄露内部 `domain.model` 枚举），订阅方在 `allowedDependencies` 声明消费（如 `realtime` 订阅 `message::event`、`message::announcement-event`），**禁业务域旁路自建第二套推送/广播通道** |
| **5. 跨服务通信** | 写走 **Outbox → RabbitMQ**；读走 **`/internal/**` + 自有 ACL** | `@OutboxHandler` 失败必须重抛，**严禁对特定消费方做点对点 HTTP 兜底**；各业务域在自身 `infrastructure/remote/` 与 `infrastructure/adapter/` 维护 HTTP ACL，**严禁在 `@Transactional` 内发起跨服务 HTTP 调用** |

**禁止**直接依赖其他域的聚合根、Repository、领域服务实现或内部包。

## Modulith 声明

```java
// 模块根包 package-info.java
@ApplicationModule(displayName = "站内消息模块", allowedDependencies = {})
@NullMarked
package com.eagle.system.message;

// 对外暴露的子包
@NamedInterface("port")
package com.eagle.order.domain.port;
```

架构验证是**纯静态分析**（不启动 Spring），PR 前必跑：

```bash
gradle :eagle-services:eagle-system-service:test --tests "*ModulithArchitectureTest"
```

测试失败时：依赖**合理** → 被依赖包加 `@NamedInterface` + 依赖方声明；依赖**错误** → 用 Port/Adapter 重构。

## 聚合根

```java
@Entity
@Getter
@NoArgsConstructor
@Table(name = "auth_account", indexes = { ... })
public class Account extends BaseAggregateRoot<Account> {

    @Enumerated(EnumType.STRING)
    private AccountStatus status = AccountStatus.ACTIVE;

    /** 静态工厂创建 */
    public static Account register(String phone) { ... }

    /** 业务方法改状态 + 注册事件，不暴露 setter */
    public void freeze(String reason) {
        this.status = AccountStatus.FROZEN;
        registerEvent(new AccountFrozenEvent(getId(), reason));
    }
}
```

- 聚合根继承 `BaseAggregateRoot<T>`，子实体继承 `BaseEntity`
- 子实体增删改必须经聚合根业务方法
- 跨聚合**只存 ID**，不建对象引用、不建物理外键（见 `04-data.md`）

## DTO 与命令/视图映射

按输入输出职责与复杂度选择（**严禁** `application` 直接引用 `interfaces.dto`）：

| 场景 | 写法 |
|---|---|
| 请求入参（写命令 / 查询条件） | `interfaces/dto/request/*Request` 提供 `toCommand()` / `toQuery()` 转为 `application/command/` 下的 `record` |
| 单聚合直返结果（无懒加载/缓存视图需求） | 应用服务直接返回领域实体，`Response` 内静态工厂 `static XxxResponse of(Domain d)` 转换 |
| 跨聚合 / 复合投影 / Redis 缓存视图 | 应用服务返回 `application/dto/*View`（或端口 Snapshot），`Response` 提供 `static XxxResponse of(*View v)` |
| 复杂多来源转换（若需要拆出辅助映射器） | `application/mapper/` 下 `@Component` Mapper（入参 `null` 返回 `null`） |

- 字段逐行显式映射；枚举输出 String 用 `.name()`
- 批量转换由调用方 `stream().map(XxxResponse::of).toList()` 或 `page.map(XxxResponse::of)`
- 映射器 / DTO 静态工厂**不访问** Repository / Service，不做跨聚合查询和业务判断

**禁止 MapStruct、ModelMapper、`BeanUtils.copyProperties`。**

## CQRS

写模型走聚合根 + Repository；读模型用 Repository 投影接口、只读 QueryPort 或独立查询服务。复杂读查询不得污染聚合根业务方法。

---

# 事件驱动

## 事件分类

| 类型 | 作用域 | 载体 | 位置 |
|---|---|---|---|
| 领域事件 | 单域内 | Spring `ApplicationEvent` | `{module}/domain/event/` |
| 集成事件（生产方） | 跨服务 | MQ（JSON） | `{producer}/infrastructure/messaging/XxxIntegrationEvent.java` |
| 集成事件（消费方） | 跨服务 | MQ（JSON） | `{consumer}/infrastructure/messaging/XxxMessage.java` —— **各消费方独立声明** |

## 发布时机：由聚合根发出

```java
// ✅ 业务方法内注册
public void pay(BigDecimal amount) {
    this.status = OrderStatus.PAID;
    registerEvent(new OrderPaidEvent(getId(), amount));
}

// ✅ 创建型事件：ID 尚未分配，用 @PostPersist 延迟注册
@PostPersist
private void onPostPersist() {
    if (profileHints != null) {
        registerEvent(new OrderCreatedEvent(getId(), orderNo));
        profileHints = null;
    }
}
```

**禁止**应用服务 / Controller 手动 `publishEvent()`；也**禁止**在 `@Transactional` 中直接 `ApplicationEventPublisher.publishEvent()` —— 用 `registerEvent()`，Spring Data 在 `save()` 后自动发布。

事件载荷用 `record`，只含跨域消费所需的最小字段，**禁止持有完整聚合根**。同一聚合的事件层级可用 `sealed interface` 收口（见 `01-java25.md`）。

## 事件处理器与可靠性分级

按投递可靠性要求分三级选择监听器实现：

1. **L1 跨服务可靠投递（Outbox → RabbitMQ）**：`@Externalized` 事件在业务事务内写入 Namastack `outbox_record`，`@OutboxHandler` 只负责投递到 MQ 并重抛异常由 Outbox 自动退避重试，**禁止吞异常或加点对点 HTTP 兜底**。
2. **L2 同服务本地/跨域事务后副作用（`AFTER_COMMIT`）**：
   - 本地缓存失效、本地轻量状态同步、Redis 清理等用 `@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)`；纯 Redis/非 DB 操作**禁止**额外加 `@Transactional`。
   - 若同服务跨模块需要写库，再叠加 `@Async("taskExecutor")` + `@Transactional(propagation = Propagation.REQUIRES_NEW)` 避免级联回滚。
3. **L3 弱实时/观测异步事件（`@Async("taskExecutor")`）**：如登录日志发送等非关键路径，必须在请求主线程提取 `ThreadLocal`（IP/User-Agent 等）构造不可变事件后，再异步发送，避免阻塞主链路。

```java
// L1 跨服务可靠投递：@Externalized 事件在业务事务中进入 Namastack Outbox。
@OutboxHandler(id = "auth.account.registered")
public void onAccountRegistered(AccountRegisteredEvent event) {
    // AMQP 发布失败必须直接重抛异常，让 Outbox 保留未完成记录并按退避策略重放（严禁点对点 HTTP 兜底）
    // 含姓名的建档消息只用专用交换机，消费者与死信均须隔离；无姓名的旧事件沿用通用路由。
    publisher.publish(event.name() == null ? "eagle_auth_events" : "eagle_system_profiles",
            "account.registered", integration);
}

// ✅ L2 同服务轻量本地副作用（如缓存失效、通知）：事务提交后异步，纯非 DB 操作不加 @Transactional
@Async("taskExecutor")
@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
public void onOrderPaid(OrderPaidEvent event) { ... }

// ✅ L2 同服务跨域写库：额外开独立事务，避免级联回滚
@Async("taskExecutor")
@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
@Transactional(propagation = Propagation.REQUIRES_NEW)
public void onOrderCreated(OrderCreatedEvent event) { ... }
```

使用 `@OutboxHandler` 或 `@ApplicationModuleListener` 时，**禁止吞掉最终异常**，否则 Outbox 会把失败事件误标记为已完成。

## 集成事件契约：字段名是唯一契约

生产方与**每个**消费方在各自模块内独立声明类，靠 JSON 字段名兼容：

```java
// ✅ 生产方
public class OrderPaidIntegrationEvent extends BaseEvent {
    private String eventVersion;   // "1.0"
    private Long orderId;
    private BigDecimal amount;
}

// ✅ 消费方——只声明本模块用得到的字段子集
public class OrderPaidMessage extends BaseEvent {
    private Long orderId;
    private BigDecimal amount;
}
```

- **禁止**消费方 `import` 生产方的 `XxxIntegrationEvent`
- **禁止**抽 "shared-events.jar" 或 `common/integration/` 共享类
- 消费方独立声明消息 DTO 以解耦跨服务部署与独立演进；
  字段改名由 `docs/contracts/*.json` 契约测试兜底（生产方 auth-service + 消费方 system-service 双向）
- 新增字段直接加；**删除 / 重命名 / 改类型 → 升 `eventVersion` 并灰度**（双发 → 切换 → 下线），过渡期 ≥ 3 个月

## Topic / Exchange / Queue 命名（AMQP）

消息中间件是 **RabbitMQ**（`eagle-amqp-starter`）。命名由
[ExchangeNaming](../../eagle-starter/eagle-amqp-starter/src/main/java/com/eagle/amqp/support/ExchangeNaming.java) 统一拼装，
业务侧只提供 `getTopic()` 的逻辑名（下划线分隔，如 `user_message_send`）：

| 对象 | 拼法 | 示例 |
|---|---|---|
| exchange | `{eagle.amqp.exchange-prefix}{topic}` | `dev_user_message_send` |
| queue | `{exchange}.{consumerGroup}` | `dev_user_message_send.system_inbox` |
| DLX / DLQ | `{exchange}.dlx` / `{queue}.dlq` | `dev_user_message_send.dlx` |

**每个消费者必须有自己的 `getConsumerGroup()`** —— 共用默认 group 会让多个消费者竞争消费同一条消息。

通配 routing key 用 `#`（`ExchangeNaming.MATCH_ALL_ROUTING_KEY`），AMQP 的 `*` 只匹配恰好一个单词，误用会导致静默收不到消息。

消息体**禁止**含密码、Token、密钥、完整证件号。

## 幂等

幂等 key 用 `BaseEvent.eventId`（时间有序 UUID），**不用** broker 的 message id（重投递会变）。

优先级：创建型 → 业务表唯一约束；状态机推进 → 条件 UPDATE + 二次 SELECT；累加型 → 业务事实表记 eventId；纯副作用 → Redis SETNX 守卫。

**没有通用的 `IdempotencyChecker`**：`eagle-amqp-starter` 曾内置一个 Redis 实现，
两个仓库使用数始终为 0，已随 2026-08 的重构删除 —— 它正好是上面优先级里最弱的一档，
而每条消费链路真正需要的幂等手段都在更前面。纯副作用场景要 SETNX 守卫，
直接用 `eagle-redis-starter`。

**禁止**用通用 inbox 表替代业务幂等。

## 跨服务一致性（无分布式事务）

跨服务一致性不使用分布式事务，只有一条标准路径：

> 账号跨服务事件通过 `registerEvent()` 注册，同事务写入 Outbox。提交后后台投递，消费方幂等处理，重试耗尽时告警。

多步骤跨聚合流程用**编排器**统一控制步骤与补偿，**禁止**用链式 `@EventListener`（状态难追踪、补偿无保证）。
超时未收敛的流程由定时任务（`eagle-scheduler-starter`）扫描处理。

Event Sourcing 仅用于需完整历史审计的少数聚合，**禁止**全业务铺开。

## 禁止清单

- 核心域或共享基础设施模块（如 `base` / `userrole` / `log`）反向依赖边缘模块（如 `operations`）
- 跨模块直接将上游查询 DTO 透传为下游 Controller 响应（缺 ACL 翻译）
- 业务模块绕开实时推送领域事件旁路自建第二套 Redis Pub/Sub / 推送通道
- 在 `@Transactional` 事务边界内发起跨服务同步 HTTP 调用，或在事务提交前执行缓存失效
- `@OutboxHandler` 针对特定消费方写点对点 HTTP 兜底，或吞异常导致 Outbox 误标完成
- 跨服务直接消费对方内部领域事件（必须转集成事件）
- 事件处理器内再次触发同一事件（无限循环）
- 事件处理器非幂等
- 死信静默吞掉（必须有 `AbstractDlqListener` + 告警）
