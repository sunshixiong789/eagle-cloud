# PostgreSQL Outbox 接入

业务服务引入 `eagle-outbox-starter`。Starter 默认启用 Spring Modulith 的 Namastack 外发模式，并将 DDL 交给 Flyway。每个服务使用自己的业务数据源和事务管理器。新服务在自己的 Flyway 序列中采用[与当前依赖版本配套的 PostgreSQL 迁移](../../eagle-services/eagle-auth-service/src/main/resources/db/migration/V202612030001__create_namastack_outbox.sql)。需要登记本地事务监听器时，另接入 Modulith JDBC 发布登记表。

1. 在聚合的事务内通过 `registerEvent` 注册带 `@Externalized` 的领域事件。将事件 ID 和发生时间写入事件载荷。账号事件使用 `eagle_auth_events::#{'account-' + #this.accountId()}`，同一账号的创建、手机号变更和删除共享排序键。
2. 用 `@OutboxHandler(id = "...")` 声明稳定的处理器 ID。处理器将持久化的身份透传给集成消息，再调用 `DomainEventPublisher.publish`。RabbitMQ 确认且消息可路由，或约定的 HTTP 兜底成功后才返回。最终失败时抛出异常。业务消费者按至少一次投递实现幂等。
3. 通过官方 `namastack.outbox.retry.*` 配置重试。认证服务采用指数退避，最多重试 8 次。重试耗尽后记录保留为 `FAILED`。同一排序键的后续事件可能等待处理，排查时同时检查该键上最早的失败记录。

## 记录保留与告警

成功记录默认保留 7 天。清理任务每分钟最多删除 1,000 条，使用 PostgreSQL 行锁跳过其他实例已认领的记录。用 `eagle.outbox.retention.completed-age`、`batch-size` 和 `interval` 调整保留期、批量和频率。按实际吞吐量配置清理能力。失败和待投递记录保留供定位和恢复。

让监控系统使用已有授权凭据采集服务的 `/actuator/prometheus`。把[告警规则](../../config/prometheus/eagle-outbox.rules.yml)加入 Prometheus 的 `rule_files`，由现有 Alertmanager 路由给服务负责人。默认阈值可按服务延迟目标调整。

| 告警 | 触发条件 | 处置 |
| --- | --- | --- |
| EagleOutboxDeliveryDelayed | 最老待投递记录超过 5 分钟并持续 2 分钟 | 检查 RabbitMQ 连接、exchange 和绑定、处理实例及同键失败记录。 |
| EagleOutboxDeliveryFailed | 存在耗尽重试的记录并持续 1 分钟 | 按 handler_id 和 record_key 定位失败。核对消费端业务状态，修复下游后重试原记录并保留原事件 ID，确认业务结果及积压回落。 |

确认原因已修复并记录处置工单后，可按记录 ID 在所属服务库重置一条终态失败记录。以下为 PostgreSQL 参数化语句，绑定要恢复的 ID；返回一行表示已交回引擎。保留原载荷、排序键及事件 ID，重新开始一轮退避重试。

```sql
UPDATE outbox_record
SET status = 'NEW', failure_count = 0, next_retry_at = now()
WHERE id = $1 AND status = 'FAILED'
RETURNING id, handler_id, record_key;
```

认证服务升级时，已有 `event_publication` 表和监听器 ID 继续支持旧载荷重放。认证服务也通过 Modulith 的清理 API 按同一保留期清理旧表中已完成的记录。新账号事件只由 Namastack 对外投递。滚动升级期间应保留两套表及原有消息路由。
