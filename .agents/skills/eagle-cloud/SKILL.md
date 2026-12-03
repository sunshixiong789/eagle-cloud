---
name: eagle-cloud
description: Eagle Cloud 底座项目的统一开发知识入口。用于开发、修改、排查或评审 Eagle Cloud 项目中的服务模块边界（Spring Modulith/Gateway WebMVC/冒烟测试）、工程门禁（NullAway/Checkstyle/ArchUnit/JaCoCo）、领域模型、异常、事件、JPA、Redis、RabbitMQ、鉴权、HTTP 客户端、幂等、审计、文件存储、定时任务、链路追踪、WebSocket 和韧性治理；按当前任务从 references 中选择性加载对应能力文档。
---

# Eagle Cloud 开发知识

这是 Eagle Cloud 项目的单一 Skill 入口。先判断任务涉及哪些服务模块或底座能力，只读取相应 reference；不要预加载全部文档。

## 使用流程

1. 读取项目根目录的 [AGENTS.md](../../../AGENTS.md) 与改动相关的 `.agents/rules/*.md`（真源在 `.agents/rules/`，`.claude/rules/` 为兼容软链接）。
2. 检查目标模块的 `build.gradle`、`package-info.java`、配置、现有实现和测试，确认当前实际使用的依赖与 API。
3. 根据下表读取最少数量的 reference。一个任务涉及多个能力时可以组合读取。
4. reference 与当前代码不一致时，以代码、测试和项目规则为准，并在结果中指出差异；不要套用不存在的旧 API。
5. 实现后运行与改动范围相称的检查（如 `checkstyleMain`、受影响服务 `test`、`jacocoTestCoverageVerification`）。

## 按需路由

| 任务或关键词 | 必读文档 |
|---|---|
| 服务模块地图、`eagle-system-service` 8 模块、`eagle-auth-service`、Spring Modulith / `@NamedInterface` / Port、Gateway WebMVC、`smokeTest`、`build-logic` / Checkstyle / NullAway / JaCoCo 门禁、新建微服务脚手架（`scaffoldService` / `verifyServiceTemplate`） | `references/service-modules.md` |
| DDD 基类、聚合根、实体、异常（含 `ForbiddenException`）、错误码、领域事件、`LogMask`、`AlertService`、`EagleAsyncProperties`、通用 DTO | `references/common.md` |
| RabbitMQ、AMQP、跨服务领域事件、Modulith / Namastack Outbox（`@OutboxHandler`）、消费者、重试、DLQ | `references/amqp.md`；事件模型同时读 `references/common.md` |
| 操作审计、`@AuditLog`、`eagle_audit_log`、审计查询（`@EnableEagleAuditLogController`） | `references/audit-log.md` |
| JPA、Hibernate、Repository、审计字段、批处理、慢 SQL | `references/data-jpa.md` |
| JPA 敏感字段加密、AES、`EncryptedStringConverter` | `references/encrypt.md`；同时读 `references/data-jpa.md` |
| 分布式 ID、Snowflake、UUID v7、TSID、NanoId、业务单号 | `references/id-generator.md` |
| 接口幂等、重复提交、Token（`GET /idempotency/token`）、业务键、结果缓存 | `references/idempotency.md`；使用 Redis 时再读 `references/redis.md` |
| Swagger、SpringDoc、OpenAPI 注解、接口分组、JWT 文档 | `references/openapi.md` |
| `system.file` 文件存储、MinIO / 本地存储、`FileStoragePort`、对象键设计 | `references/oss-minio.md` |
| Redis 缓存、分布式锁、限流、布隆过滤器、计数器、延迟队列、Pub/Sub | `references/redis.md` |
| 熔断、重试、超时、声明式限流（`@RateLimit`）、Resilience4J、fallback | `references/resilience.md` |
| OAuth2 Resource Server、JWT、权限、`@PreAuthorize`、当前用户、`InternalServiceSecurity`（`/internal/**`）、黑名单撤销检查 | `references/resource-server.md` |
| Servlet 同步服务调用、`RestClient`、`@HttpExchange`、Header 透传、内部服务 OAuth2 Client Credentials（`EagleOAuth2RestServiceClientFactory`） | `references/restclient.md` |
| XXL-JOB、分布式定时任务、分片任务 | `references/scheduler.md` |
| Trace、Span、OpenTelemetry、OTLP、W3C TraceContext、Tempo、Prometheus、MDC | `references/tracing.md` |
| `system.realtime` / `system.message` 实时推送、WebSocket、STOMP、`ChatPushPort` / `RealtimePushPort`、离线消息 | `references/websocket.md`；集群消息涉及 Redis 时再读 `references/redis.md` |
| 用户明确说“按 eagle flow 走”“启动 eagle flow”或“走 eagle flow” | `references/feature-flow.md` |

## 组合规则

- 涉及跨模块 / 跨服务协作、Gateway 或构建门禁时，先读 `references/service-modules.md`。
- Servlet 同步调用下游服务读 `references/restclient.md`；内部 `/internal/**` 服务端校验同时读 `references/resource-server.md`。
- 涉及鉴权的接口先读 `references/resource-server.md`；还要生成 Swagger 鉴权说明时再读 `references/openapi.md`。
- 涉及跨服务事件时读 `references/amqp.md`；同进程领域事件只需结合 `references/common.md` 和现有 Spring 事件实现。
- `references/feature-flow.md` 只允许用户显式触发，普通新增功能、修复或重构不自动进入该流程。

## 内容边界

- `references/` 汇总当前 15 个现役 Starter 与业务服务模块（含 `system.file`、`system.realtime` 等模块级能力）的用法、配置、示例和限制。
- 所有生产 Java `interface`（含示例代码中的接口契约）及其公开方法须附带中文 Javadoc，以通过 `checkstyleMain` 门禁。
- 文档中若提及已移除组件仅作为迁移或避坑说明，使用前必须以当前代码、`settings.gradle` 和测试为准。
