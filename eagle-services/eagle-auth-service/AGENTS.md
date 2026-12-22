# eagle-auth-service 模块规则

本服务为认证授权核心服务，采用单一有界上下文 `com.eagle.auth.core`（应用根包 `com.eagle.auth` 仅放 `EagleAuthApplication` 与 `@Modulithic`）。详细契约见 `../docs/service-modules.md` 与 `../../.agents/skills/eagle-cloud/references/outbox.md`。

## 模块与契约红线

- `@ConfigurationProperties` 配置类置于与四层平级的 `com.eagle.auth.core.config`，避免 `interfaces` / `application` 读取配置触发 ArchUnit 跨层违例。
- 跨服务集成事件走 Spring Modulith + Namastack Outbox（`@Externalized` + `@OutboxHandler` → `outbox_record` → RabbitMQ）。注册消息有姓名时只投递 `eagle_system_profiles`，无姓名及旧注册事件走 `eagle_auth_events`，路由键同为 `account.registered`。两条路径的消费和死信必须分开绑定，禁止双发或回落。
  - `eventId` / `occurredOn` 必须在业务事务内生成并持久化进载荷；
  - `@OutboxHandler` 投递失败必须重抛异常，禁止吞异常导致静默标记 `COMPLETED`，也**禁止对特定消费方加点对点 HTTP 兜底**；
  - 弱实时观测事件（如登录日志）必须在请求主线程提取 `ThreadLocal` 上下文后，再通过 `@Async("taskExecutor")` 异步发送；纯 Redis/非 DB 监听器（如 `AccountSecurityEventHandler`）**禁止**加 `@Transactional`。
- 修改集成事件字段后，必须执行 `updateEventContracts` 同步 `docs/contracts/*.json`，并验证 `auth` / `system` 两侧 `IntegrationEventContractTest`。
- 修改 `/internal/**` 内部接口时，同步更新 `docs/contracts/internal/` 并跑通 `InternalApiContractTest`。
- 自定义 `SecurityFilterChain` 必须显式接入 `EagleJwtAuthenticationConverter`；修改 `@Entity` 须同步新增 Flyway 迁移脚本。

## 常用验证命令

```bash
./gradlew :eagle-services:eagle-auth-service:test :eagle-services:eagle-auth-service:checkstyleMain
./gradlew :eagle-services:eagle-auth-service:updateEventContracts
```
