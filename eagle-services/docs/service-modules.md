# Eagle Cloud 服务模块地图与工程门禁

本文件汇总 `eagle-services/` 下各服务的 Spring Modulith 模块划分、跨模块 Port / `@NamedInterface`、网关边界、冒烟测试与 `build-logic` 构建门禁。

## 一、仓库模块全景（对齐 `settings.gradle`）

| 分类 | 模块 | 职责说明 |
|---|---|---|
| BOM 与构建约定 | `eagle-bom`、`build-logic` | 统一版本对齐与 4 个约定插件：`eagle.java-conventions`、`eagle.service-conventions`、`eagle.starter-conventions`、`eagle.publishing-conventions` |
| 业务与基础设施服务 | `eagle-system-service`、`eagle-auth-service`、`eagle-gateway-service`、`eagle-monolith-service` | 系统域单体模块化服务、认证授权核心服务、WebMVC 网关服务、**无 Gateway/RabbitMQ/Consul 单体聚合启动壳** |
| 端到端冒烟测试 | `eagle-smoke-test` | `JvmTestSuite`（`smokeTest`），消费三服务 `bootJar` 产物配合 Testcontainers 验证 PostgreSQL / RabbitMQ / Consul |
| 现役 Starter（15 个） | `common`、`data-jpa`、`restclient`、`openapi`、`redis`、`resource-server`、`tracing`、`amqp`、`outbox`、`scheduler`、`resilience`、`encrypt`、`audit-log`、`idempotency`、`id-generator` | 均以 `eagle-{name}-starter` 命名，职责与用法见 [Starter 集中索引](../../docs/EagleStarter集中索引.md) |

## 二、`eagle-system-service` Spring Modulith 8 模块地图

各业务模块内部统一遵循 DDD 四层：`interfaces -> application -> domain <- infrastructure`。模块间仅允许通过显式声明的 `allowedDependencies` 与 `@NamedInterface` 协作：

| 模块包 (`com.eagle.system.*`) | `allowedDependencies` | 对外 `@NamedInterface` / 核心接口 | 核心职责 |
|---|---|---|---|
| `userrole` | `base::dead-letter`、`log::query` | `query`（`UserRoleStatisticsQuery`） | 用户档案、角色与分配规则、授权快照、认证账号查询 ACL |
| `log` | `base::dead-letter` | `query`（`LogQueries`） | 系统操作日志、登录日志、统计趋势与审计查询 |
| `operations` | `log::query`、`userrole::query` | — | 运营看板、在线会话监控与强退 ACL、Consul/Actuator 服务状态探测 ACL |
| `message` | `{}` | `event`（`UserMessageCreatedEvent`）、`announcement-event`（`AnnouncementPublishedEvent`） | 通用站内消息中心（消费 `user_message_send`）与公告、事务后缓存失效 |
| `realtime` | `message::event`、`message::announcement-event` | —（`MessageRealtimePushListener` 订阅事件；`ChatPushPort`） | STOMP WebSocket 长连接、聊天入口与 Redis 集群广播 |
| `file` | `{}` | —（内部 `FileStoragePort`） | 文件元数据管理、本地 / MinIO 对象存储上传下载与软删除 |
| `dictionary` | `{}` | — | 数据字典与字典项管理 |
| `base` | `{}` | `dead-letter`（`DeadLetterStore`） | 服务级安全配置、共享死信持久化存储 |

## 三、`eagle-auth-service` 模块与跨服务契约

- **单一有界上下文**：业务代码全部位于 `com.eagle.auth.core`（`allowedDependencies = {}`），应用根包 `com.eagle.auth` 仅放 `EagleAuthApplication` 与 `@Modulithic` 声明，避免 `ApplicationModules.verify()` 将 DDD 四层误判为模块循环依赖。
- **平级配置包**：`com.eagle.auth.core.config` 与四层平级存放 `@ConfigurationProperties` 绑定类，避免 `interfaces` / `application` 读取配置时触发跨层依赖告警。
- **跨服务集成方式**：
  - **异步事件**：通过 Namastack Outbox（`@Externalized`、`@OutboxHandler`）从 `outbox_record` 投递到 RabbitMQ exchange `eagle_auth_events`（不设点对点 HTTP 兜底；已废弃的 `account.phone-changed` 默认关闭外发）。修改集成事件字段后，须执行 `./gradlew :eagle-services:eagle-auth-service:updateEventContracts` 同步 `docs/contracts/*.json`，并跑通两侧 `IntegrationEventContractTest`。
  - **内部 HTTP 端点**：通过 OAuth2 `client_credentials` + `InternalServiceSecurity` 保护 `/internal/**` 端点，供 `eagle-system-service` 各业务域（`userrole`、`operations`）通过各自 ACL 客户端调用；`auth` 自身通过 `EagleOAuth2RestServiceClientFactory` 调用 `system` 的 `/internal/authorization/{accountId}`。

## 四、`eagle-gateway-service`（Gateway WebMVC）、`eagle-monolith-service` 与 `eagle-smoke-test`

- **Gateway WebMVC**：基于 Spring Cloud Gateway Server WebMVC（Servlet + Java 25 虚拟线程），`spring.application.name` 为 `gateway-server`。严禁 import 业务服务包或引入 WebFlux / Reactor 类型（`ArchitectureBoundaryTest` 静态拦截）；Filter 与异常处理器顺序严格从 `Ordered.HIGHEST_PRECEDENCE` 正向递增（详见 `.agents/rules/09-gateway.md`）。
- **单体聚合服务（`eagle-monolith-service`）**：依赖 `eagle-auth-service` 与 `eagle-system-service` 的库 JAR（`jar` 产物排除独立 `application*.yml`、`banner.txt`、`favicon.ico`，不影响各自 `bootJar` 独立部署），通过双模式开关在不破坏微服务架构边界的前提下聚合成单进程启动：
  - `eagle.deployment.mode=monolith`：停用双方 `/internal/**` 与各自独立 `SecurityFilterChain`、HTTP ACL 远程客户端与 `ConsulActuatorProbeAdapter`，改由 `MonolithSecurityConfig`、4 个进程内桥接适配器（`LocalAuthorizationAdapter` / `LocalAccountQueryAdapter` / `LocalOnlineSessionAdapter` / `LocalRuntimeProbeAdapter`）与 `MonolithOpenApiConfig` 接管。
  - 去 Gateway：`MonolithCorsConfig`、`MonolithInternalPathBlockingFilter` 与 `MonolithPrefixStripFilter`（自动剥离 `/auth/**`、`/system/**`，含 `/auth/userinfo`、`/system/ws-stomp/**`）接管网关入口职责。
  - 零 RabbitMQ / Consul：`eagle.amqp.transport=in-memory` 启用 `InMemoryDomainEventPublisher`（JSON 序列化 + AMQP Topic 路由匹配）并排除 `RabbitAutoConfiguration`；Consul Config/Discovery 全部关闭。
  - 单库 `public` schema 多模块 Flyway 迁移：`auth` 与 `system` 的 SQL 脚本分别隔离于 `db/migration/auth/` 与 `db/migration/system/`（i18n 分别位于 `i18n/auth-messages` 与 `i18n/system-messages`），`MonolithFlywayConfiguration` 按 `auth -> system` 顺序使用独立历史表（`flyway_schema_history_auth` / `flyway_schema_history_system`）迁移并通过 `IdempotentSharedTableResourceProvider` 自动幂等处理公共表 `eagle_audit_log`。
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

## 单体聚合双模式（`eagle-monolith-service`）

除独立部署的微服务与网关外，仓库提供 `eagle-services/eagle-monolith-service` 作为开箱即用的单体聚合启动壳（去掉 Gateway、Consul 与 RabbitMQ，多服务共用单库 `public` schema）：

- **双模式发布与资源隔离**：`eagle-auth-service` 与 `eagle-system-service` 通过 `eagle.publishing-conventions` 发布普通 JAR（可执行胖包归档为 `-exec.jar`），并由 `eagle.service-conventions` 在普通 JAR 中自动排除各自 `application*.yml`、`banner.txt` 与 `static/favicon.ico`。各服务 SQL 与国际化资源均按 `db/migration/{serviceKey}/*.sql`、`i18n/{serviceKey}-messages_{zh_CN,en}.properties` 隔离。
- **底座零侵入协同**：
  - **去网关入口防护与前缀兼容**：`eagle-common-starter` 的 `MonolithWebAutoConfiguration` 自动装配 CORS（`prod`/`staging` fail-fast）、`/internal/**` 与带前缀 `actuator` 阻断过滤器及 `/auth`、`/system` 前缀剥离过滤器；`AuthWebSecurityConfig` 统一接管安全链并放行 `eagle.resource-server.permit-paths`。
  - **进程内跨服务调用**：设置 `eagle.http-client.in-process-all: true` 后，`eagle-restclient-starter` 通过 `InProcessClientHttpRequestFactory` 将 `@HttpExchange` 请求直连本进程 `DispatcherServlet` 并自动跳过 OAuth2 client-credentials 取票，无需手写本地桥接适配器。
  - **进程内事件与单库 Flyway 自动发现**：`eagle.amqp.transport: in-memory` 启用 `InMemoryDomainEventPublisher`；`MonolithFlywayAutoConfiguration` 自动发现类路径下 `db/migration/*/*.sql`（`auth` 优先）按模块独立历史表顺序迁移并幂等规范化共享表 `eagle_audit_log`；`MonolithDefaultsEnvironmentPostProcessor` 自动汇总 `messages` 与 `classpath*:i18n/*-messages*.properties`。
