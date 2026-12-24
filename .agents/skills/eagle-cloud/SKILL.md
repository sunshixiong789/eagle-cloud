---
name: eagle-cloud
description: >-
  基于 Eagle Cloud 底座（com.eagle:eagle-bom、com.eagle.service Gradle 插件或任意
  com.eagle:eagle-*-starter）开发、接入、修改、排查或评审 Spring Boot 4 / Java 25 业务微服务的统一开发知识入口。
  当项目使用 com.eagle:* 依赖、新建 Eagle 微服务，或涉及 DDD/Modulith 分层、工程门禁（NullAway/Checkstyle/ArchUnit/JaCoCo）、
  异常错误码、JPA、Redis、RabbitMQ、事务发件箱（Outbox）、OAuth2 资源服务器、RestClient、OpenAPI、
  接口幂等、分布式 ID、操作审计、字段加密、定时任务、链路追踪和韧性限流时使用；按需加载对应 references 文档。
---

# Eagle Cloud 底座开发指南

这是面向**所有基于 Eagle Cloud 底座构建的业务微服务**的自包含（Self-Contained）单一 Skill 入口。先判断当前任务涉及哪些能力，只读取最少数量的 `references/*.md`；不要一次性加载全部文档。

<!-- fullstack:start -->
在带有 `web/` 的全栈仓库修改公共接口时，衔接同级 `eagle-contract-sync/SKILL.md`。涉及页面交付再读 `eagle-fullstack-feature/SKILL.md`。
<!-- fullstack:end -->

## 使用流程

1. 若当前工作区根目录（或目标子目录）存在 `AGENTS.md`，先阅读它以了解该服务的本地约定；底座级通用规范直接阅读 `references/conventions.md`。
2. 检查目标服务的 `build.gradle`、`package-info.java`、`application*.yml` 与相邻实现，确认当前已引入的 `com.eagle:eagle-*-starter` 和版本。
3. 按下表只读取本次任务需要的 1–3 份 `references/*.md`（涉及多个能力时组合读取）。
4. 若文档与当前服务实际代码或依赖版本存在差异，以实际代码与测试为准并在结果中说明，禁止臆造不存在的旧 API。
5. 修改后运行与改动范围相称的检查（`./gradlew checkstyleMain test`，涉及领域分支或公共变更补跑 `jacocoTestCoverageVerification`）。

## 按需路由

| 任务或关键词 | 必读文档 |
|---|---|
| 新建独立业务服务、`com.eagle.service` 插件、`eagle-bom`、Maven/Nexus 接入、`scaffoldService -Pmode=standalone`、对接 Auth/Gateway/Consul、跨仓复用本 Skill | `references/getting-started.md` |
| 底座核心规范、Boot 4 / Jackson 3 / Java 25、DDD 分层、Modulith、NullAway、Checkstyle（接口中文 Javadoc / `record` DTO）、ArchUnit、禁 WebFlux、高频踩坑速查 | `references/conventions.md` |
| 异常体系（`AppException` / `ForbiddenException` / `ErrorCode`）、`BaseEvent`、`LogMask`、`AlertService`、`BusinessMetrics`、`DistributedLock` 接口、`AsyncConfig`、灰度/压测、`AbstractLayeredArchitectureTest` | `references/common.md` |
| JPA、Hibernate、`BaseAggregateRoot<T>`、`BaseEntity`、审计字段（`createBy/createTime`）、Flyway、批处理、慢 SQL、投影与 `@EntityGraph` | `references/data-jpa.md` |
| Redis 缓存、`@Cacheable`、Redisson 分布式锁、击穿防护（`getWithMutex` 4 参）、限流、布隆过滤器、计数器、延迟队列、Pub/Sub | `references/redis.md` |
| RabbitMQ、AMQP、跨服务领域事件、`DomainEventPublisher`、`AbstractAmqpListener`、消费者、重试、DLQ | `references/amqp.md`；事件模型同时读 `references/common.md` |
| 事务发件箱、`eagle-outbox-starter`、Namastack Outbox、`@Externalized`、`@OutboxHandler`、`outbox_record` 清理与监控、失败重放 | `references/outbox.md`；外发 RabbitMQ 时同时读 `references/amqp.md` |
| OAuth2 Resource Server、JWT、权限、`@PreAuthorize`、`SecurityUtils` / `EagleUser`、`InternalServiceSecurity`（`/internal/**`）、黑名单撤销 | `references/resource-server.md` |
| Servlet 同步服务调用、`RestClient`、`@HttpExchange`、Header 透传、内部 OAuth2 Client Credentials（`EagleOAuth2RestServiceClientFactory`） | `references/restclient.md` |
| Swagger、SpringDoc、OpenAPI 注解、接口分组、JWT 文档、`/internal/**` 过滤、`@ApiDeprecation` | `references/openapi.md` |
| 接口幂等、`@Idempotent`、Token（`GET /idempotency/token`）、业务键、结果缓存 | `references/idempotency.md`；使用 Redis 时同时读 `references/redis.md` |
| 分布式 ID、Snowflake、UUID v7、TSID、NanoId、业务单号 | `references/id-generator.md` |
| 熔断、重试、超时、声明式限流（`@RateLimit`）、Resilience4J、fallback | `references/resilience.md` |
| 操作审计、`@AuditLog`、`eagle_audit_log`、审计查询（`@EnableEagleAuditLogController`） | `references/audit-log.md` |
| JPA 敏感字段加密、AES-256、`EncryptedStringConverter` | `references/encrypt.md`；同时读 `references/data-jpa.md` |
| XXL-JOB、分布式定时任务、分片任务、`XxlJobHelper` | `references/scheduler.md` |
| Trace、Span、OpenTelemetry、OTLP、W3C TraceContext、Tempo、Prometheus、MDC | `references/tracing.md` |
| 用户明确说“按 eagle flow 走”“启动 eagle flow”或“走 eagle flow” | `references/feature-flow.md` |

## 组合规则

- 新建服务或首次接入底座：先读 `references/getting-started.md` + `references/conventions.md`。
- 涉及跨服务同步调用：调用端读 `references/restclient.md`，被调端 `/internal/**` 校验读 `references/resource-server.md`。
- 涉及鉴权接口且需补充文档：读 `references/resource-server.md` + `references/openapi.md`。
- 涉及跨服务可靠事件：外发端读 `references/outbox.md` + `references/amqp.md`，消费端读 `references/amqp.md` + `references/common.md`；同进程领域事件只需结合 `references/common.md` 和 Spring `ApplicationEvent`。
- `references/feature-flow.md` 仅允许用户显式触发，普通需求或修复不自动进入。

## 内容边界

- 本 Skill 涵盖当前 **15 个现役 Starter** 与底座通用工程规范，所有依赖示例均以对外 Maven 坐标（`com.eagle:eagle-*-starter` + `com.eagle:eagle-bom`）为准，不依赖 `eagle-cloud` 仓库内部路径。
- 所有生产 Java `interface`（含示例代码中的接口契约）及其公开/包级方法须附带中文 Javadoc，以通过 `checkstyleMain` 门禁。
