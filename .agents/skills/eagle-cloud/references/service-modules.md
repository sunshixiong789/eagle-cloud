---
name: eagle-service-modules
description: Use when working across service bounded contexts, Spring Modulith module boundaries (@ApplicationModule / @NamedInterface / Port), Gateway WebMVC, smoke tests, or build-logic quality gates (NullAway, Checkstyle, ArchUnit, JaCoCo) in eagle-cloud
---

# Eagle Cloud 服务模块地图与工程门禁

本文件汇总 `eagle-services/` 下各服务的 Spring Modulith 模块划分、跨模块 Port / `@NamedInterface`、网关边界、冒烟测试与 `build-logic` 构建门禁。

## 一、仓库模块全景（对齐 `settings.gradle`）

| 分类 | 模块 | 职责说明 |
|---|---|---|
| BOM 与构建约定 | `eagle-bom`、`build-logic` | 统一版本对齐与 4 个约定插件：`eagle.java-conventions`、`eagle.service-conventions`、`eagle.starter-conventions`、`eagle.publishing-conventions` |
| 业务与基础设施服务 | `eagle-system-service`、`eagle-auth-service`、`eagle-gateway-service` | 系统域单体模块化服务、认证授权核心服务、WebMVC 网关服务 |
| 端到端冒烟测试 | `eagle-smoke-test` | `JvmTestSuite`（`smokeTest`），消费三服务 `bootJar` 产物配合 Testcontainers 验证 PostgreSQL / RabbitMQ / Consul |
| 现役 Starter（15 个） | `common`、`data-jpa`、`restclient`、`openapi`、`redis`、`resource-server`、`tracing`、`amqp`、`outbox`、`scheduler`、`resilience`、`encrypt`、`audit-log`、`idempotency`、`id-generator` | 均以 `eagle-{name}-starter` 命名；已移除的 Starter 不得再引用 |

## 二、`eagle-system-service` Spring Modulith 8 模块地图

各业务模块内部统一遵循 DDD 四层：`interfaces -> application -> domain <- infrastructure`。模块间仅允许通过显式声明的 `allowedDependencies` 与 `@NamedInterface` 协作：

| 模块包 (`com.eagle.system.*`) | `allowedDependencies` | 对外 `@NamedInterface` / 核心接口 | 核心职责 |
|---|---|---|---|
| `userrole` | `log::query`、`operations::port` | `port`（`AccountQueryPort`、`AccountDeadLetterPort`） | 用户档案、角色与分配规则、授权快照 |
| `log` | `{}` | `query`（`LogQueries`）、`dead-letter`（`LoginDeadLetterPort`） | 系统操作日志、登录日志、统计趋势与审计查询 |
| `operations` | `log::query` | `port`（`OnlineSessionPort`、`UserRoleStatisticsPort`） | 运营看板、在线会话监控与强退、服务状态 |
| `message` | `{}` | `realtime-push`（`RealtimePushPort`） | 通用站内消息中心（消费 `user_message_send`）与公告读位游标 |
| `realtime` | `message::realtime-push` | —（实现 `RealtimePushPort` 与 `ChatPushPort`） | STOMP WebSocket 长连接、聊天入口与 Redis 集群广播 |
| `file` | 默认（无跨模块业务依赖） | —（内部 `FileStoragePort`） | 文件元数据管理、本地 / MinIO 对象存储上传下载与软删除 |
| `dictionary` | `{}` | — | 数据字典与字典项管理 |
| `base` | `userrole::port`、`log::dead-letter`、`operations::port` | — | 服务级安全配置、共享 Auth HTTP 客户端、各出站 Port 适配器（`AccountQueryAdapter`、`OnlineSessionAdapter`、`DeadLetterAdapter`） |

## 三、`eagle-auth-service` 模块与跨服务契约

- **单一有界上下文**：业务代码全部位于 `com.eagle.auth.core`（`allowedDependencies = {}`），应用根包 `com.eagle.auth` 仅放 `EagleAuthApplication` 与 `@Modulithic` 声明，避免 `ApplicationModules.verify()` 将 DDD 四层误判为模块循环依赖。
- **平级配置包**：`com.eagle.auth.core.config` 与四层平级存放 `@ConfigurationProperties` 绑定类，避免 `interfaces` / `application` 读取配置时触发跨层依赖告警。
- **跨服务集成方式**：
  - **异步事件**：通过 Spring Modulith / Namastack（`@Externalized`、`@OutboxHandler`）从 `outbox_record` 投递到 RabbitMQ exchange `eagle_auth_events`。修改集成事件字段后，须执行 `./gradlew :eagle-services:eagle-auth-service:updateEventContracts` 同步 `docs/contracts/*.json`，并跑通两侧 `IntegrationEventContractTest`。
  - **内部 HTTP 端点**：通过 OAuth2 `client_credentials` + `InternalServiceSecurity` 保护 `/internal/**` 端点，供 `eagle-system-service` 调用；`auth` 自身通过 `EagleOAuth2RestServiceClientFactory` 调用 `system` 的 `/internal/authorization/{accountId}`。

## 四、`eagle-gateway-service`（Gateway WebMVC）与 `eagle-smoke-test`

- **Gateway WebMVC**：基于 Spring Cloud Gateway Server WebMVC（Servlet + Java 25 虚拟线程），`spring.application.name` 为 `gateway-server`。严禁 import 业务服务包或回流 WebFlux / Reactor 类型（`ArchitectureBoundaryTest` 静态拦截）；Filter 与异常处理器顺序严格从 `Ordered.HIGHEST_PRECEDENCE` 正向递增（详见 `.agents/rules/09-gateway.md`）。
- **端到端冒烟测试**：`:eagle-services:eagle-smoke-test:smokeTest` 使用 Testcontainers 拉起 PostgreSQL、RabbitMQ、Consul 并加载三服务 `bootJar` 验证完整链路，不进入默认 `test` / `check`。

## 五、工程质量门禁与常用验证命令

| 门禁 | 触发阶段 | 约束内容 |
|---|---|---|
| **NullAway** | `compileJava` | 生产包声明 `@NullMarked`（JSpecify），显式标注 `@Nullable`，空值契约编译期报错 |
| **Checkstyle** | `checkstyleMain`（含 `check`） | 校验 4 条规则：`entityLombok`（JPA 实体禁 `@Data`/`@Builder`）、`recordDto`（`interfaces.dto` 顶层类型必须为 `record`）、`interfaceJavadoc` / `interfaceMethodJavadoc`（所有生产 Java `interface` 及其公开/包级方法必须编写中文 Javadoc） |
| **ArchUnit / Modulith** | `test` | `AbstractLayeredArchitectureTest`（四层依赖、禁 `@Value`、禁冗余/无效 `@PreAuthorize`、禁物理外键、全局唯一 `@Index` 等）、`ModulithArchitectureTest`、`ArchitectureBoundaryTest` |
| **JaCoCo** | `jacocoTestCoverageVerification` | 各模块指令覆盖率基线 + `*.domain.model` 包 **≥ 60% 分支覆盖率** |

常用命令：

```bash
./gradlew checkstyleMain                                                  # 全仓 Checkstyle 门禁
./gradlew :eagle-services:eagle-system-service:test                       # 单服务单测与架构测试
./gradlew :eagle-services:eagle-auth-service:test --tests "*ModulithArchitectureTest"
./gradlew :eagle-services:eagle-auth-service:updateEventContracts         # 同步跨服务集成事件契约
./gradlew build jacocoTestCoverageVerification                            # 公共契约 / Starter / Gradle 变更全检
./gradlew :eagle-services:eagle-smoke-test:smokeTest                      # 显式端到端冒烟测试
./gradlew -p build-logic test verifyServiceTemplate                       # 脚手架生成器单测与防腐蚀端到端校验
./gradlew publishPluginsToMavenLocal                                      # 发布 com.eagle.{service,java,starter} 插件到本机 Maven
./gradlew publishPluginsToNexus                                           # 发布约定插件（含内置 checkstyle.xml）到 Nexus
```

## 六、新建微服务脚手架（`scaffoldService`）

新增业务微服务时**优先使用 Gradle 脚手架任务**生成标准底座（自动补齐 `@NullMarked`、`@Modulithic` + `@ApplicationModule`、四套 Profile 与隔离管理端口、ECS 日志、双语 i18n、`LayeredArchitectureTest`、`ModulithArchitectureTest`、`ProfileConfigurationTest` 及接入清单），不要手工复制旧服务代码：

```bash
# 仓库内新增服务（生成到 eagle-services/eagle-order-service）
./gradlew scaffoldService -Pname=order -Pport=8083 -PmgmtPort=18083 -PerrorCodeBase=50000 -Pfeatures=jpa,redis,amqp,idempotency

# 外部独立仓库生成（如 ease-mind）
./gradlew scaffoldService -Pmode=standalone -PtargetDir=../ease-mind/ease-order-service \
  -Pgroup=com.easemind -PbasePackage=com.easemind.order -Pname=order -Pport=8083 -PmgmtPort=18083 -Pfeatures=jpa,redis
```

可选 `features`（逗号分隔）：`jpa`、`redis`、`amqp`、`idempotency`（自动带 `redis`）、`id-generator`、`resilience`、`audit-log`、`encrypt`、`scheduler`、`outbox`（自动带 `jpa`）。

## 关联规则

- `.agents/rules/02-architecture.md` — DDD 分层、Modulith 与集成事件契约
- `.agents/rules/07-checklist.md` — 必跑命令与自检清单
- `.agents/rules/08-quality.md` — 守护机制现状与质量上限
- `.agents/rules/09-gateway.md` — Gateway WebMVC 边界与 Filter 顺序
