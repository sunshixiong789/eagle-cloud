# Outbox 接入

业务服务引入 `eagle-outbox-starter`。Starter 默认启用 Spring Modulith 的 Namastack 外发模式（`SINGLE` 单运行时模式），并将 Namastack 与 Modulith 的 DDL 初始化交给 Flyway。每个服务需使用自己的业务数据源与事务管理器（通常通过 `eagle-data-jpa-starter` 或 `spring-boot-starter-jdbc` 提供）；若同时使用 `@ApplicationModuleListener` 等本地事务监听能力，还需引入事件发布登记仓储（例如 `spring-modulith-starter-jdbc` 提供的 `event_publication`）。

- **PostgreSQL 16 服务**：将 `classpath:db/outbox/postgresql` 添加到 `spring.flyway.locations`（保留服务原有 `classpath:db/migration`）。若迁移版本号与服务已有迁移冲突，将 [PostgreSQL 脚本](src/main/resources/db/outbox/postgresql/V202612030001__create_namastack_outbox.sql) 纳入服务自己的下一条时间戳迁移。
- **MySQL 8.4 服务**：接入 `com.mysql:mysql-connector-j` 和 `org.flywaydb:flyway-mysql`，把 `classpath:db/outbox/mysql` 添加到 `spring.flyway.locations`。若迁移版本冲突，将 [MySQL 脚本](src/main/resources/db/outbox/mysql/V202612030001__create_namastack_outbox.sql) 纳入服务自己的下一条迁移。JDBC URL 使用 `connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true`。

1. 在聚合的事务内通过 `registerEvent` 注册带 `@Externalized` 的领域事件（例如 `topic::#{'key-' + #this.id()}` 指定排序键），并将稳定的事件 ID 与发生时间写入载荷。
2. 用 `@OutboxHandler(id = "...")` 声明稳定的处理器 ID。处理器将持久化的事件身份透传给集成消息，再调用 `DomainEventPublisher.publish`。Broker 确认且消息可路由（或约定的 HTTP 兜底成功）后才返回；最终失败时抛出异常。业务消费者按至少一次投递实现幂等。
3. 通过官方 `namastack.outbox.retry.*` 配置重试策略（默认 `exponential`，可在服务配置中调整 `max-retries` 等）。重试耗尽后记录保留为 `FAILED`。同一排序键的后续事件可能等待处理，排查时同时检查该键上最早的失败记录。

## 记录保留与告警

成功记录默认保留 7 天（`eagle.outbox.retention.completed-age`）。清理任务默认每 1 分钟（`interval`）执行一次，每批最多认领并删除 1,000 条（`batch-size`），认领和删除共用短事务并跳过其他实例锁定的记录；若存在积压，单轮最多连续清理 100 批（默认 10 万条）以追平写入速率。失败和待投递记录长期保留供定位和恢复。

- Starter 注册指标 `eagle.outbox.oldest.pending`（最老 `NEW` 记录等待时长，秒）与 `eagle.outbox.retention.purged`（累计清理条数）。
- Namastack 自身通过 `OutboxInstanceMetricsMeterBinder` 暴露 `outbox_records{outbox_record_status=...}`，每次抓取会按状态执行 `COUNT(*)`；高吞吐服务建议合理控制 `completed-age` 以免全表统计放大数据库负载。

让监控系统采集服务的 `/actuator/prometheus`，把[告警规则](../../config/prometheus/eagle-outbox.rules.yml)加入 Prometheus 的 `rule_files`，由 Alertmanager 路由给服务负责人。

| 告警 | 触发条件 | 处置 |
| --- | --- | --- |
| `EagleOutboxDeliveryDelayed` | 最老待投递记录超过 5 分钟并持续 2 分钟 | 检查 RabbitMQ 连接、exchange 和绑定、处理实例及同键失败记录。 |
| `EagleOutboxDeliveryFailed` | 存在耗尽重试的记录并持续 1 分钟 | 按 `handler_id` 和 `record_key` 定位失败。核对消费端业务状态，修复下游后重试原记录并保留原事件 ID，确认业务结果及积压回落。 |

修复原因并记录处置工单后，在所属服务库执行 [重试 SQL](src/main/resources/db/outbox/operations/retry_failed.sql)，绑定记录 ID（使用自定义表名时替换 SQL 中的 `outbox_record`）。受影响行数为 1 表示已交回引擎并清空 `failure_reason`，0 表示记录不存在或当前状态不是 `FAILED`。重试沿用原载荷、排序键及事件 ID。
