# 04 · 架构规范与四大工程门禁

> 上一篇：[03 · 产品开发实战（从 0 到 1）](03-product-development.md) · 下一篇：[05 · 测试、可观测性与部署导航](05-deployment-and-ops.md)

本手册浓缩了 `.agents/rules/00~09` 的核心工程铁律，帮助团队成员快速对齐 DDD 边界、多租户、安全、数据/缓存/消息约束、Java 25 / Boot 4 避坑点以及四大自动化门禁。

---

## 一、DDD 分层与 Spring Modulith 协作红线

- **四层依赖方向**：`interfaces -> application -> domain <- infrastructure`，领域层严禁依赖 Spring Web / JPA 基础设施实现。
- **跨模块五类场景决策**：
  1. **同服务同步读**：上游暴露 `@NamedInterface("query")` 纯只读 OHS（禁混写操作），下游在 `domain/port/` + `infrastructure/adapter/` 做 ACL 转换；禁止核心域或 `base` 反向依赖边缘模块。
  2. **同服务强一致写协同（受控例外）**：仅限核心域生命周期强一致场景，通过显式 `@NamedInterface("command")` 或反转 `@NamedInterface("port")` 暴露（如 `userrole -> tenant::command / tenant::port`），禁止扩散到边缘模块。
  3. **同服务异步通知**：通过 `@NamedInterface("event")` 发布 `BaseEvent`，禁止业务域旁路自建第二套推送/广播通道。
  4. **跨服务同步读**：走 `/internal/**` + `InternalServiceSecurity`（OAuth2 `client_credentials`），由业务域自有 `infrastructure/remote/` 发起，**严禁在 `@Transactional` 内发起远程调用**。
  5. **跨服务异步写**：聚合根 `registerEvent()` → Namastack Outbox → RabbitMQ（`@OutboxHandler` 失败必须重抛，禁止对特定消费方加点对点 HTTP 兜底）。

---

## 二、多租户机制铁律

- **实体基类**：多租户隔离表统一继承 `TenantBaseAggregateRoot<T>` / `TenantAuditableEntity` / `TenantBaseEntity`，由基类提供 `@TenantId` 与 `TenantEntityGuard` fail-closed `@PrePersist` 防护；**禁止**手写 `@TenantId`、重复遮蔽 `tenantId` 或暴露 `public setTenantId`。
- **上下文与请求头防护**：`GatewayTenantHeaderFilter`（网关）+ `TenantContextFilter`（下游）联合校验；普通用户严禁通过 `X-Tenant-Id` 伪造跨租户请求（返回 403 `17002`），切租户必须经 `/oauth2/token`（`grant_type=tenant_switch`）重签 JWT。
- **实时撤权**：`SystemJwtAuthenticationConverter` 核验当前签发租户与角色是否仍然有效；原租户停用、成员移除或角色被回收时立即返回 401。

---

## 三、认证安全与接口契约

- **默认要求认证**：`eagle-resource-server-starter` 默认 `anyRequest().authenticated()`，**禁止**写冗余的 `@PreAuthorize("isAuthenticated()")` 或无效的 `@PreAuthorize("permitAll()")`（ArchUnit 自动拦截）。
- **公开端点声明**：运行时放行配在 `eagle.resource-server.permit-paths` 或 `SecurityFilterChain`，Controller 上使用空 `@SecurityRequirements` 标注，使 OpenAPI 自动输出 `security: []` 与 `x-eagle-auth.public = true`。
- **当前用户获取**：统一使用 `SecurityUtils.getCurrentUser()` / `getCurrentUserId()` 或 `@AuthenticationPrincipal EagleUser`（不用原始 `Jwt`）。
- **零包装与错误码**：Controller 直接返回业务 DTO `record`（无 `ApiResult`）；异常全部走 `ErrorCode` 工厂方法（404 `toNotFoundException()`、403 `toForbiddenException()`、409 `toConflictException()`、400 `toDomainException()`、500 `toServiceException()`）。

---

## 四、数据、缓存与消息核心约定

| 领域 | 必须遵守的约定 |
|---|---|
| **JPA 与 Schema** | 审计字段为 `createBy / updateBy / createTime / updateTime`（无默认 `deleted`）；聚合间只存 ID，**禁物理外键**；枚举用 `@Enumerated(EnumType.STRING)`；索引名含表名前缀全局唯一；默认 `ddl-auto: validate`，改表必补 Flyway 脚本。 |
| **缓存边界** | 共享业务快照（如字典 `DICT_TYPE`/`DICT_TYPES` v5 30m、看板 `DASHBOARD_STATS` 5m）由 Redis（Redisson）承载；Caffeine 仅限网关局部治理；事务内改库后在 `@TransactionalEventListener(AFTER_COMMIT)` 清缓存。 |
| **消息与 Outbox** | `eventId` 在业务事务创建事件时固化；消费端独立声明 `XxxMessage`（禁 import 上游事件类）并按 `eventId` 幂等；AMQP 消费者继承 `AbstractAmqpListener<T>` 并手写构造器；DLQ 遵循 [RabbitMQ 死信队列策略](../rabbitmq-dlq-policy.md)。 |
| **配置与脱敏** | 统一 `@ConfigurationProperties`（禁 `@Value("${...")`）；日志脱敏用 `LogMask`；禁提交 `.env`、`gradle.properties` 与真实凭据。 |

---

## 五、Java 25 / Spring Boot 4 / Jackson 3 高频避坑

| 踩坑点 | 错误记忆（Boot 3 / Jackson 2） | 本仓正确写法 |
|---|---|---|
| Jackson 3 包路径 | `com.fasterxml.jackson.databind.ObjectMapper` | `tools.jackson.databind.ObjectMapper`（注解仍在 `com.fasterxml.jackson.annotation.*`） |
| 异步执行器 Bean | `eagleTaskExecutor` | `taskExecutor`（开虚拟线程须设 `eagle.async.concurrency-limit > 0`） |
| 分布式锁签名 | `tryLock(key, Duration, ...)` | `DistributedLock.tryLock(key, long waitSec, long leaseSec, Supplier)` |
| 缓存击穿工具 | 3 参数 | `CacheProtectionUtil.getWithMutex(key, Duration ttl, Supplier<T> loader, Class<T> type)` |
| 网关属性前缀 | `spring.cloud.gateway.*`（WebFlux） | `spring.cloud.gateway.server.webmvc.*`（纯 Servlet） |
| 时间与金额 | `LocalDateTime.now()` / `double` | 注入 `java.time.Clock`；金额用 `BigDecimal`（禁 `new BigDecimal(double)`） |

---

## 六、四大自动化工程门禁速查

| 门禁 | 触发任务 | 常见报错与修复 |
|---|---|---|
| **NullAway** | `compileJava` | 报 `passing @Nullable parameter` / `returning @Nullable`：确认子包有 `package-info.java` 的 `@NullMarked`，可空处显式标 `@Nullable`，去除冗余 `@NonNull`。 |
| **Checkstyle** | `checkstyleMain` | 4 条硬规则：① JPA 实体禁 `@Data`/`@Builder`；② `interfaces.dto` 顶层须为 `record`；③④ 所有生产源码 Java `interface` 及公开/包级方法必须编写中文 Javadoc。 |
| **ArchUnit / Modulith** | `test` | `LayeredArchitectureTest`（四层依赖、禁 `@Value`、禁无效 `@PreAuthorize`、禁物理外键、索引唯一、多租户防篡改）与 `ModulithArchitectureTest`（模块边界无豁免）。 |
| **JaCoCo** | `jacocoTestCoverageVerification` | 各模块指令覆盖率基线 + `*.domain.model` 包 **≥ 60% 分支覆盖率**（优先给领域行为与异常分支补单测）。 |

---

## 七、AI 工具协作体系

- 根目录 [AGENTS.md](../../AGENTS.md)（及 Claude Code 入口 [CLAUDE.md](../../CLAUDE.md)）为统一规则入口，按需路由至 `.agents/rules/00~09` 与 `.agents/skills/`。
- 详细专题规则：[.agents/rules/00-core.md](../../.agents/rules/00-core.md) ~ [09-gateway.md](../../.agents/rules/09-gateway.md)，底座 Starter 实战见 [.agents/skills/eagle-cloud/SKILL.md](../../.agents/skills/eagle-cloud/SKILL.md)。
<!-- fullstack:start -->
- 涉及前后端联动或前端开发时，结合 [web/AGENTS.md](../../web/AGENTS.md)、[.agents/skills/eagle-fullstack-feature/SKILL.md](../../.agents/skills/eagle-fullstack-feature/SKILL.md) 与 [web/contracts/API_INDEX.md](../../web/contracts/API_INDEX.md) 使用。
<!-- fullstack:end -->
