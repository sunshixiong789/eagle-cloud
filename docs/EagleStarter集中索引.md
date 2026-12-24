# Eagle Starter 集中索引

> 返回 [文档中心](README.md) · 结合实战阅读：[03 · 产品开发实战](guide/03-product-development.md) · [新建项目与模块指南](新建项目与模块指南.md)
>
> 本文档索引全部 **15 个现役 Starter**（以 `settings.gradle` 为准，当前版本 `2.0.0-SNAPSHOT`）。所有业务功能 Starter 均遵循「引入即生效，不设 `eagle.xxx.enabled` 总开关」原则（仅跨底座多租户开关 `eagle.tenant.enabled` 例外）。

---

## 一、15 个现役 Starter 能力矩阵

| 场景分类 | Starter（点击查看 `USAGE.md`） | 核心注解 / 入口类 | 关键配置前缀 | 依赖前提 |
|---|---|---|---|---|
| **核心基础（必引）** | [eagle-common-starter](../eagle-starter/eagle-common-starter/USAGE.md) | `ErrorCode`、`AppException`、`BaseEvent`、`LogMask`、`@ApiDeprecation`、`DistributedLock` | `eagle.async` / `eagle.tenant` / `eagle.gray` | 无（全部 Starter 公共基座） |
| **数据访问（JPA）** | [eagle-data-jpa-starter](../eagle-starter/eagle-data-jpa-starter/USAGE.md) | `BaseAggregateRoot`、`TenantBaseAggregateRoot`、`BaseEntity`、单库多模块 Flyway | `spring.jpa` / `spring.flyway` | PostgreSQL（驱动内置） |
| **缓存 / 锁 / 限流** | [eagle-redis-starter](../eagle-starter/eagle-redis-starter/USAGE.md) | `CacheProtectionUtil`、`RedisDistributedLock`、`RedisRateLimiter`、布隆过滤器 | `eagle.redis` | Redis（Redisson 共享业务快照） |
| **OAuth2 资源服务器** | [eagle-resource-server-starter](../eagle-starter/eagle-resource-server-starter/USAGE.md) | `SecurityUtils`、`EagleUser`、`EagleJwtAuthenticationConverter`、`InternalServiceSecurity` | `eagle.resource-server` | JWT / JWKS 端点 |
| **同步服务调用** | [eagle-restclient-starter](../eagle-starter/eagle-restclient-starter/USAGE.md) | `@HttpExchange`、`EagleOAuth2RestServiceClientFactory`、Header 透传与进程内短路 | `eagle.http-client` | Servlet WebMVC |
| **OpenAPI 文档** | [eagle-openapi-starter](../eagle-starter/eagle-openapi-starter/USAGE.md) | `@Tag` / `@Operation` / `@SecurityRequirements`、`x-eagle-*` AI 契约元数据、`/internal/**` 过滤 | `eagle.openapi` | SpringDoc 3.2 |
| **链路追踪与指标** | [eagle-tracing-starter](../eagle-starter/eagle-tracing-starter/USAGE.md) | OpenTelemetry W3C TraceContext、OTLP、Prometheus、MDC `traceId` | `eagle.tracing` | 可选 OTLP 收集器 |
| **消息队列（AMQP）** | [eagle-amqp-starter](../eagle-starter/eagle-amqp-starter/USAGE.md) | `DomainEventPublisher`、`AbstractAmqpListener`、重试与 DLQ（单体模式自动切内存分发） | `eagle.amqp` | 微服务需 RabbitMQ |
| **事务发件箱** | [eagle-outbox-starter](../eagle-starter/eagle-outbox-starter/USAGE.md) | `@Externalized`、`@OutboxHandler`、`outbox_record` 清理与指标 | `namastack.outbox` / `eagle.outbox` | `eagle-data-jpa-starter` |
| **分布式 ID** | [eagle-id-generator-starter](../eagle-starter/eagle-id-generator-starter/USAGE.md) | `IdGenerator`（Snowflake / UUID v7 / TSID / NanoId / 业务单号） | `eagle.id-generator` | `eagle-common-starter` |
| **接口幂等** | [eagle-idempotency-starter](../eagle-starter/eagle-idempotency-starter/USAGE.md) | `@Idempotent`（`TOKEN` / `BUSINESS_KEY` / `RESULT_CACHE`） | `eagle.idempotency` | `eagle-redis-starter` |
| **限流与容错韧性** | [eagle-resilience-starter](../eagle-starter/eagle-resilience-starter/USAGE.md) | `@RateLimit`、Resilience4j 熔断 / 重试 / 超时 | `eagle.resilience` / `resilience4j` | `eagle-common-starter` |
| **定时任务** | [eagle-scheduler-starter](../eagle-starter/eagle-scheduler-starter/USAGE.md) | `@XxlJob`、`XxlJobHelper`（单体模式自动由 `LocalXxlJobScheduler` 接管） | `eagle.xxl-job` | 微服务需 XXL-JOB Admin |
| **字段级加密** | [eagle-encrypt-starter](../eagle-starter/eagle-encrypt-starter/USAGE.md) | `EncryptedStringConverter`（AES-256 JPA `@Convert`） | `eagle.encrypt` | `eagle-data-jpa-starter` |
| **操作审计** | [eagle-audit-log-starter](../eagle-starter/eagle-audit-log-starter/USAGE.md) | `@AuditLog`、`@EnableEagleAuditLogController`、`eagle_audit_log` | `eagle.audit-log` | `eagle-data-jpa-starter` |

---

## 二、Starter 依赖拓扑

```mermaid
flowchart BT
  common["eagle-common-starter<br/>（全部 Starter 公共基础）"]
  jpa["eagle-data-jpa-starter"]
  redis["eagle-redis-starter<br/>（DistributedLock 实现）"]
  amqp["eagle-amqp-starter"]
  outbox["eagle-outbox-starter"]
  idem["eagle-idempotency-starter"]
  encrypt["eagle-encrypt-starter"]
  audit["eagle-audit-log-starter"]
  tracing["eagle-tracing-starter"]
  rest["eagle-restclient-starter"]
  rs["eagle-resource-server-starter"]
  others["openapi / id-generator / resilience / scheduler"]

  jpa --> common
  redis --> common
  amqp --> common
  rest --> common
  rs --> common
  tracing --> common
  others --> common
  outbox --> jpa
  encrypt --> jpa
  audit --> jpa
  idem --> redis
  tracing -.->|"透传上下文"| rest
  tracing -.->|"透传上下文"| amqp
```

---

## 三、推荐场景选型套餐

### 1. 标准业务微服务（CRUD + 鉴权 + 缓存 + 文档 + 监控）

```gradle
implementation platform('com.eagle:eagle-bom')

implementation 'com.eagle:eagle-common-starter'
implementation 'com.eagle:eagle-data-jpa-starter'
implementation 'com.eagle:eagle-redis-starter'
implementation 'com.eagle:eagle-resource-server-starter'
implementation 'com.eagle:eagle-openapi-starter'
implementation 'com.eagle:eagle-tracing-starter'
implementation 'com.eagle:eagle-restclient-starter'
```

### 2. 高并发交易 / 订单服务（在标准套餐基础上追加）

```gradle
implementation 'com.eagle:eagle-amqp-starter'
implementation 'com.eagle:eagle-outbox-starter'
implementation 'com.eagle:eagle-idempotency-starter'
implementation 'com.eagle:eagle-id-generator-starter'
implementation 'com.eagle:eagle-resilience-starter'
```

跨服务一致性通过本地事务内 `registerEvent()` → Namastack Outbox → RabbitMQ，配合消费方按 `eventId` 幂等保障。

### 3. 合规敏感数据与运营治理（按需追加）

```gradle
implementation 'com.eagle:eagle-encrypt-starter'    // 手机号/证件号等字段 AES-256 加密
implementation 'com.eagle:eagle-audit-log-starter'  // @AuditLog 异步审计留痕
implementation 'com.eagle:eagle-scheduler-starter'  // 分布式定时任务
```

> 文件存储与实时推送为 `eagle-system-service` 内置业务模块能力，接入见 [System 服务说明](../eagle-services/eagle-system-service/README.md)。

---

## 四、开发规范联动与新项目接入

规则真源在 `.agents/rules/`，底座 Skill 参考手册在 `.agents/skills/eagle-cloud/references/`：

| 规则文档 | 关联 Starter |
|---|---|
| `00-core.md` / `01-java25.md` | 全部 |
| `02-architecture.md` | `eagle-common-starter` / `eagle-amqp-starter` / `eagle-outbox-starter` |
| `03-api-error.md` | `eagle-common-starter`（`ErrorCode`）/ `eagle-openapi-starter` |
| `04-data.md` | `eagle-data-jpa-starter` / `eagle-encrypt-starter` |
| `05-security.md` | `eagle-resource-server-starter` / `eagle-audit-log-starter` |
| `06-boot4.md` | `eagle-restclient-starter`（含 Starter 自动配置规范） |

优先使用脚手架创建新服务（完整参数与验证流程见 [新建项目与模块指南](新建项目与模块指南.md) 与 [Gradle 发布与使用指南](Gradle发布与使用指南.md)）：

```bash
# 独立业务仓库（先发布 ./gradlew publishPluginsToMavenLocal publishToMavenLocal 或发至 Nexus）
./gradlew scaffoldService -Pmode=standalone -PtargetDir=../acme/acme-order-service \
  -Pgroup=com.acme -PbasePackage=com.acme.order -Pname=order -Pport=8083 -PmgmtPort=18083 -Pfeatures=jpa,redis,amqp

# 同仓新增服务（生成到 eagle-services/eagle-order-service）
./gradlew scaffoldService -Pname=order -Pport=8083 -PmgmtPort=18083 -PerrorCodeBase=50000 -Pfeatures=jpa,redis,amqp
```
