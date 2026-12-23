# Eagle Cloud 服务模块地图与工程门禁

2.x 的[架构评审、实施路线图与验收标准](../../docs/architecture/README.md)及[架构决策索引](../../docs/adr/README.md)记录目标与现状的差异。

本文件汇总 `eagle-services/` 下各服务的 Spring Modulith 模块划分、跨模块 Port / `@NamedInterface`、网关边界、冒烟测试与 `build-logic` 构建门禁。

## 一、仓库模块全景（对齐 `settings.gradle`）

| 分类 | 模块 | 职责说明 |
|---|---|---|
| BOM 与构建约定 | `eagle-bom`、`build-logic` | 统一版本对齐与 4 个约定插件：`eagle.java-conventions`、`eagle.service-conventions`、`eagle.starter-conventions`、`eagle.publishing-conventions` |
| 业务与基础设施服务 | `eagle-system-service`、`eagle-auth-service`、`eagle-gateway-service`、`eagle-monolith-service` | 系统域单体模块化服务、认证授权核心服务、WebMVC 网关服务、**无 Gateway/RabbitMQ/Consul 单体聚合启动壳** |
| 端到端冒烟测试 | `eagle-smoke-test` | `smokeTest` 验证三服务，`monolithSmokeTest` 用单体 `bootJar` 复用租户端到端场景 |
| 现役 Starter（15 个） | `common`、`data-jpa`、`restclient`、`openapi`、`redis`、`resource-server`、`tracing`、`amqp`、`outbox`、`scheduler`、`resilience`、`encrypt`、`audit-log`、`idempotency`、`id-generator` | 均以 `eagle-{name}-starter` 命名，职责与用法见 [Starter 集中索引](../../docs/EagleStarter集中索引.md) |

## 二、`eagle-system-service` Spring Modulith 9 模块地图

各业务模块内部统一遵循 DDD 四层：`interfaces -> application -> domain <- infrastructure`。模块间仅允许通过显式声明的 `allowedDependencies` 与 `@NamedInterface` 协作：

| 模块包 (`com.eagle.system.*`) | `allowedDependencies` | 对外 `@NamedInterface` / 核心接口 | 核心职责 |
|---|---|---|---|
| `userrole` | `base::dead-letter`、`log::query`、`tenant::query`、`tenant::command`、`tenant::port` | `query`（`UserRoleStatisticsQuery`）；适配实现 `tenant::port`（`TenantRoleValidationAdapter`、`TenantRoleProvisioningAdapter`、`TenantAccountLifecycleAdapter`） | 用户档案、角色定义、授权快照、认证账号查询 ACL |
| `tenant` | `{}` | `query`（`TenantMembershipQuery` 纯只读）、`command`（`TenantMembershipCommand` 受控写协同）、`event`（`TenantCreatedEvent`）、`port`（`TenantRoleValidationPort`、`TenantRoleProvisioningPort`、`TenantAccountLifecyclePort`） | 多租户主数据管理、成员关系、账号-租户角色权威归属（`TenantMember`）与默认租户引导 |
| `log` | `base::dead-letter` | `query`（`LogQueries`） | 系统操作日志、登录日志、统计趋势与审计查询 |
| `operations` | `log::query`、`userrole::query` | — | 运营看板、在线会话监控与强退 ACL、Consul/Actuator 服务状态探测 ACL |
| `message` | `tenant::query` | `event`（`UserMessageCreatedEvent`）、`announcement-event`（`AnnouncementPublishedEvent`） | 通用站内消息中心（消费 `user_message_send`）与公告、事务后缓存失效 |
| `realtime` | `message::event`、`message::announcement-event` | —（`MessageRealtimePushListener` 订阅事件；`ChatPushPort`） | STOMP WebSocket 长连接、聊天入口与 Redis 集群广播 |
| `file` | `userrole::query`、`tenant::query` | —（内部 `FileStoragePort`） | 文件元数据管理、本地 / MinIO 对象存储上传下载与软删除 |
| `dictionary` | `{}` | — | 数据字典与字典项管理 |
| `base` | `{}` | `dead-letter`（`DeadLetterStore`） | 服务级安全配置、共享死信持久化存储 |

成员读取经 `userrole` 自有端口 `MembershipReads` 和 `TenantMembershipReadAdapter` 接入 `tenant::query`。角色初始化器 `RoleDataInitializer` 也使用该端口。成员写协同沿用 `tenant::command` 与反转的 `tenant::port`，保持原事务边界。

手动加人、补建默认租户成员、指定初始 Owner 均在本地事务中先锁账号生命周期行，再操作租户。注销事件先锁同一账号并标记删除，随后按租户编码升序锁定租户、清理成员。指定 Owner 和新增成员均要求 System 具有本地账号档案且生命周期未终止。未知账号、注册尚未同步和已注销都返回 HTTP 404（`10001`），不占名额。注册事件延迟时待同步后重试，持锁期间不向 Auth 请求校验。角色校验和账号生命周期端口均为成员服务的必需依赖。成员引用的角色不可直接删除（409，`20020`），先解除关联再删除。存量异常引用按[操作手册](../../deploy/operations/README.md)核查。

System 与单体的用户 JWT 认证使用 `SystemJwtAuthenticationConverter`。令牌绑定了租户或携带角色时，`AuthorizationQueryApplicationService.isGrantCurrent` 从本地数据库核对签发时的租户与角色，不更新成员活跃时间。原租户不可用、成员失去资格或任一原有角色被收回时返回 HTTP 401。新授予的角色需要重新签发令牌才会生效。尚未绑定租户且无角色的登录令牌保留原有自助入口。独立 Auth 的用户请求、已建立的长连接以及已登录的浏览器会话须分别验证。

## 三、`eagle-auth-service` 模块与跨服务契约

- **单一有界上下文**：业务代码全部位于 `com.eagle.auth.core`（`allowedDependencies = {}`），应用根包 `com.eagle.auth` 仅放 `EagleAuthApplication` 与 `@Modulithic` 声明，避免 `ApplicationModules.verify()` 将 DDD 四层误判为模块循环依赖。
- **业务黑名单**按 `auth_blacklist(type, value)` 唯一键核实生效状态。每实例最多同时执行 4 个此类检查查询，超额或数据库不可读时拒绝继续并返回服务不可用错误码。登录过滤器将不可用映射为 HTTP 503。Redis 集合用于同步和修复，未命中、异常、旧值均不决定放行。提交后按当前规则同步，过时的新增事件不能取消新一轮会话。此策略与令牌 JTI 撤销分开。
- **平级配置包**：`com.eagle.auth.core.config` 与四层平级存放 `@ConfigurationProperties` 绑定类，避免 `interfaces` / `application` 读取配置时触发跨层依赖告警。
- **跨服务集成方式**：
  - **异步事件**：通过 Namastack Outbox（`@Externalized`、`@OutboxHandler`）从 `outbox_record` 投递到 RabbitMQ。带姓名的注册只发往 [System 专用交换机](../eagle-auth-service/README.md#管理员创建用户档案) `eagle_system_profiles`，其余沿用 `eagle_auth_events`（不设点对点 HTTP 兜底；已废弃的 `account.phone-changed` 默认关闭外发）。修改集成事件字段后，须执行 `./gradlew :eagle-services:eagle-auth-service:updateEventContracts` 同步 `docs/contracts/*.json`，并跑通两侧 `IntegrationEventContractTest`。
  - **内部 HTTP 端点**：通过 OAuth2 `client_credentials` + `InternalServiceSecurity` 保护 `/internal/**` 端点，供 `eagle-system-service` 各业务域（`userrole`、`operations`）通过各自 ACL 客户端调用；`auth` 自身通过 `EagleOAuth2RestServiceClientFactory` 调用 `system` 的 `/internal/authorization/{accountId}`。

## 四、`eagle-gateway-service`（Gateway WebMVC）、`eagle-monolith-service` 与 `eagle-smoke-test`

- **Gateway WebMVC**：基于 Spring Cloud Gateway Server WebMVC（Servlet + Java 25 虚拟线程），`spring.application.name` 为 `gateway-server`。严禁 import 业务服务包或引入 WebFlux / Reactor 类型（`ArchitectureBoundaryTest` 静态拦截）；Filter 与异常处理器顺序严格从 `Ordered.HIGHEST_PRECEDENCE` 正向递增（包含 `GatewayTenantHeaderFilter` 防租户头伪造及 `GatewayRateLimitFilter` 多租户令牌桶分桶，详见 `.agents/rules/09-gateway.md`）。
- **单体聚合服务（[`eagle-monolith-service`](../eagle-monolith-service/README.md)）**：依赖 `eagle-auth-service` 与 `eagle-system-service` 的普通 `jar`（`eagle.service-conventions` 自动排除独立 `application*.yml`、`banner.txt`、`static/favicon.ico`，不影响各自 `bootJar` 独立部署），通过 `eagle.deployment.mode=monolith` 聚合成单进程启动，详见 [`eagle-monolith-service/README.md`](../eagle-monolith-service/README.md)：
  - 入口与安全接管：`MonolithWebAutoConfiguration`（CORS、`MonolithInternalPathBlockingFilter`、`MonolithPrefixStripFilter` 自动剥离 `/auth`、`/system` 前缀）接管网关入口职责；`AuthWebSecurityConfig` 统一接管安全链（停用 `AuthInternalSecurityConfig` 与 `SystemSecurityConfig`）。
  - 进程内调用与事件：`eagle.http-client.in-process-all=true` 通过 `InProcessClientHttpRequestFactory` 直调本进程 `DispatcherServlet` 并跳过 OAuth2 取票；`eagle.amqp.transport=in-memory` 启用 `InMemoryDomainEventPublisher` 并排除 `RabbitAutoConfiguration`；Consul Config/Discovery 全部关闭（由 `LocalRuntimeProbeAdapter` 接管探测），`eagle.xxl-job.mode=local` 由本地调度器接管 `@XxlJob`。
  - 多模块 Flyway 与 i18n 自动发现：`MonolithFlywayAutoConfiguration` 扫描 `classpath*:db/migration/*/*.sql`（`auth` 优先，独立历史表 `flyway_schema_history_<module>`）并通过 `IdempotentSharedTableResourceProvider` 自动幂等处理 5 张共享表（`eagle_audit_log`、`event_publication`、`outbox_record`、`outbox_instance`、`outbox_partition`）；`MonolithDefaultsEnvironmentPostProcessor` 自动汇总 `messages` 与 `classpath*:i18n/*-messages*.properties`。
- **端到端冒烟测试**：`:eagle-services:eagle-smoke-test:smokeTest` 使用 Testcontainers 拉起 PostgreSQL、RabbitMQ、Consul 并加载三服务 `bootJar` 验证完整链路。`monolithSmokeTest` 使用单体、PostgreSQL 与 Redis 验证同组租户用例。二者均需显式运行。

## 五、工程质量门禁与常用验证命令

| 门禁 | 触发阶段 | 约束内容 |
|---|---|---|
| **NullAway** | `compileJava` | 生产包声明 `@NullMarked`（JSpecify），显式标注 `@Nullable`，空值契约编译期报错 |
| **Checkstyle** | `checkstyleMain`（含 `check`） | 校验 4 条规则：`entityLombok`（JPA 实体禁 `@Data`/`@Builder`）、`recordDto`（`interfaces.dto` 顶层类型必须为 `record`）、`interfaceJavadoc` / `interfaceMethodJavadoc`（所有生产 Java `interface` 及其公开/包级方法必须编写中文 Javadoc） |
| **ArchUnit / Modulith** | `test` | `AbstractLayeredArchitectureTest`（四层依赖、禁 `@Value`、禁冗余/无效 `@PreAuthorize`、禁物理外键、全局唯一 `@Index`、多租户实体禁止暴露 `public setTenantId` / 不得重复遮蔽 `tenantId` 或手写 `@TenantId`）、`ModulithArchitectureTest`、`ArchitectureBoundaryTest` |
| **JaCoCo** | `jacocoTestCoverageVerification` | 各模块指令覆盖率基线 + `*.domain.model` 包 **≥ 60% 分支覆盖率** |

常用命令：

```bash
./gradlew checkstyleMain                                                  # 全仓 Checkstyle 门禁
./gradlew :eagle-services:eagle-system-service:test                       # 单服务单测与架构测试
./gradlew :eagle-services:eagle-auth-service:test --tests "*ModulithArchitectureTest"
./gradlew :eagle-services:eagle-auth-service:updateEventContracts         # 同步跨服务集成事件契约
./gradlew build jacocoTestCoverageVerification                            # 公共契约 / Starter / Gradle 变更全检
./gradlew :eagle-services:eagle-smoke-test:smokeTest                      # 三服务端到端冒烟测试
./gradlew :eagle-services:eagle-smoke-test:monolithSmokeTest              # 单体租户端到端冒烟测试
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

### 成员分页与统计

在同库部署的 System 内，`tenant::query` 的 `TenantMembershipQuery.activeAccounts` 通过公开的 Criteria 条件表达活跃成员范围和可选角色，成员实体留在租户模块。`userrole` 的 `MemberUserReads` 适配器把条件应用到本地用户查询，数据库执行筛选、排序、分页和聚合。用户列表仅按当前页账号批量加载角色。新查询应保持租户范围和稳定排序，不能先收集完整租户的账号集合。可运行[成员规模诊断](../../deploy/verification/README.md#成员规模与生成服务验证)对照执行计划。
