# Outbox 接入

业务服务引入 `eagle-outbox-starter`。Starter 默认启用 Spring Modulith 的 Namastack 外发模式，并将 DDL 交给 Flyway。每个服务使用自己的业务数据源和事务管理器。Spring Modulith 2.2 还需要一个事件发布登记仓储，例如 `spring-modulith-starter-jdbc` 提供的 `event_publication`。认证服务已有依赖和迁移。

- PostgreSQL 16 服务可在自己的 Flyway 序列中采用 [Namastack 1.10.1 PostgreSQL 迁移](../../eagle-services/eagle-auth-service/src/main/resources/db/migration/V202612030001__create_namastack_outbox.sql)。
- MySQL 8.4 服务接入 `com.mysql:mysql-connector-j` 和 `org.flywaydb:flyway-mysql`，把 `classpath:db/outbox/mysql` 添加到 `spring.flyway.locations`，保留服务原有迁移路径。若迁移版本冲突或已被超越，将 [MySQL 脚本](src/main/resources/db/outbox/mysql/V202612030001__create_namastack_outbox.sql) 纳入服务自己的下一条迁移。JDBC URL 使用 `connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true`。

1. 在聚合的事务内通过 `registerEvent` 注册带 `@Externalized` 的领域事件。将事件 ID 和发生时间写入事件载荷。账号事件使用 `eagle_auth_events::#{'account-' + #this.accountId()}`，同一账号的创建、手机号变更和删除共享排序键。
2. 用 `@OutboxHandler(id = "...")` 声明稳定的处理器 ID。处理器将持久化的身份透传给集成消息，再调用 `DomainEventPublisher.publish`。RabbitMQ 确认且消息可路由，或约定的 HTTP 兜底成功后才返回。最终失败时抛出异常。业务消费者按至少一次投递实现幂等。
3. 通过官方 `namastack.outbox.retry.*` 配置重试。认证服务采用指数退避，最多重试 8 次。重试耗尽后记录保留为 `FAILED`。同一排序键的后续事件可能等待处理，排查时同时检查该键上最早的失败记录。

## 记录保留与告警

成功记录默认保留 7 天。清理任务每轮最多删除 1,000 条，认领和删除共用一个事务，并跳过其他实例锁定的记录。用 `eagle.outbox.retention.completed-age`、`batch-size` 和 `interval` 调整保留期、批量和频率。默认间隔为一分钟。失败和待投递记录保留供定位和恢复。

让监控系统使用已有授权凭据采集服务的 `/actuator/prometheus`。把[告警规则](../../config/prometheus/eagle-outbox.rules.yml)加入 Prometheus 的 `rule_files`，由现有 Alertmanager 路由给服务负责人。默认阈值可按服务延迟目标调整。

| 告警 | 触发条件 | 处置 |
| --- | --- | --- |
| EagleOutboxDeliveryDelayed | 最老待投递记录超过 5 分钟并持续 2 分钟 | 检查 RabbitMQ 连接、exchange 和绑定、处理实例及同键失败记录。 |
| EagleOutboxDeliveryFailed | 存在耗尽重试的记录并持续 1 分钟 | 按 handler_id 和 record_key 定位失败。核对消费端业务状态，修复下游后重试原记录并保留原事件 ID，确认业务结果及积压回落。 |

修复原因并记录处置工单后，在所属服务库执行 [重试 SQL](src/main/resources/db/outbox/operations/retry_failed.sql)，绑定记录 ID。使用自定义表名时替换 SQL 中的 `outbox_record`。受影响行数为 1 表示已交回引擎，0 表示记录不存在或当前状态不是 `FAILED`。重试沿用原载荷、排序键及事件 ID。

## 认证服务手机号事件

`EAGLE_AUTH_EVENTS_PHONE_CHANGED_EXTERNALIZATION_ENABLED` 默认是 `true`。确认目标环境没有外部订阅方后，可以设为 `false`。使用生产 Consul 配置时，将此键写入 `config/auth,prod/data` 并重启所有 Auth 实例。新的改号操作仍在 Auth 生效，改号事件停止进入 Outbox。

1. 在 Auth 库查询 `handler_id = 'auth.account.phone-changed'` 且 `status = 'FAILED'` 的记录，核对 `id`、`record_key` 和处置工单。
2. 对确认退役的记录执行 `SELECT eagle_archive_retired_phone_change(?, ?)`，绑定原记录 ID 和处置原因。返回 1 表示记录已原子移入 `eagle_outbox_retired_record`，返回 0 表示没有符合条件的记录。归档含原始载荷，应沿用 Outbox 载荷的访问权限。
3. 核对同排序键的后续删除记录达到 `COMPLETED`，并确认 System 的用户副本已删除。仍有订阅方的环境保持外发，修复 RabbitMQ 路由后按原记录 ID 重试。

认证服务升级时，已有 `event_publication` 表和监听器 ID 继续支持旧载荷重放。认证服务也通过 Modulith 的清理 API 按同一保留期清理旧表中已完成的记录。新账号事件只由 Namastack 对外投递。滚动升级期间应保留两套表及原有消息路由。System 的 MQ 消费和 HTTP 同步入口都切换到新版本后，删除标记覆盖两条投递路径。此保证依赖 Auth 的 `account_id` 永不复用。
