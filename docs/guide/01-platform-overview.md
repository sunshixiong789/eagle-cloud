# 01 · 平台全景与架构地图

> 返回 [文档中心](../README.md) · 下一篇：[02 · 本地快速上手与排错](02-quick-start.md)

本手册帮助你在 5 分钟内掌握 Eagle Cloud（`2.0.0-SNAPSHOT`）的架构定位、精确技术栈、单体/微服务双部署形态、服务模块地图与 15 个可复用 Starter 能力版图。

---

## 一、定位与核心设计理念

- **架构模式**：**DDD（领域驱动设计）+ 六边形架构（Ports & Adapters）+ Spring Modulith 模块化单体**，从第一天就用编译期与测试期静态门禁守住边界，保留随时向独立微服务拆分的低成本路径。
- **运行模型**：全栈统一采用 **纯 Servlet（Spring WebMVC）+ Java 25 虚拟线程**，明确**禁用 WebFlux / Reactor**，降低调试与线程上下文传递复杂度。
- **双部署零侵入**：业务服务的代码只写一套，通过 `eagle.deployment.mode` 即可在**单体聚合（Lite / HA）**与**三服务微服务**之间无缝切换。
- **治理内建**：所有工程规范（空安全、DTO 形态、接口 Javadoc、模块边界、领域分支覆盖率、契约防漂移）均通过 `build-logic` Gradle 插件沉淀为离线可执行的自动化门禁。

---

## 二、精确技术栈基线

版本真源位于 [gradle/libs.versions.toml](../../gradle/libs.versions.toml) 与 [eagle-bom/build.gradle](../../eagle-bom/build.gradle)：

| 分类 | 技术 / 组件 | 精确版本 | 备注 |
|---|---|---|---|
| 语言与构建 | Java / Gradle Wrapper | Java 25（未开 `--enable-preview`）/ Gradle `9.9.2` | Groovy DSL，子模块不写第三方版本号 |
| 核心框架 | Spring Boot / Spring Cloud / Spring Modulith | `4.2.0` / `2026.0.0` / `2.2.0` | 纯 Servlet + 虚拟线程 |
| 序列化与 ORM | Jackson 3 / Hibernate | `tools.jackson.*` / Hibernate 7.4.x | 注解仍在 `com.fasterxml.jackson.annotation.*` |
| 数据库与迁移 | PostgreSQL / Flyway | JDBC `42.7.15`（PG 16） | 默认 `ddl-auto: validate`，禁 `update` |
| 缓存与锁 | Redis（Redisson） | `4.8.0` | 业务共享快照走 Redisson；Caffeine 仅限网关局部治理 |
| 消息与发件箱 | RabbitMQ / Namastack Outbox | Spring AMQP / `1.10.1` | 本地事务写 Outbox，提交后异步投递 MQ |
| 注册与配置 | HashiCorp Consul | Consul 1.20 | 微服务模式使用；单体模式自动关闭 |
| 文档与存储 | SpringDoc OpenAPI / MinIO / XXL-JOB | `3.2.1` / `9.0.4` / `3.5.0` | 离线导出 OpenAPI 3.1 快照 |
| 静态门禁 | NullAway / Checkstyle / ArchUnit / JaCoCo | `0.14.4` / `14.5.0` / `1.5.1` / `0.8.16` | Error Prone `2.53.0` |
<!-- fullstack:start -->
| 前端底座 | React / TypeScript / Rsbuild / AntD / Tailwind | React 19 / TS 5.9 / AntD v6 / Tailwind v4 | 位于 `web/`，预置 MF 2.0，独立构建发布 |
<!-- fullstack:end -->

---

## 三、双部署形态对比

```mermaid
flowchart TB
  subgraph Monolith["单体聚合形态（eagle-monolith-service :8080）"]
    MApp["EagleMonolithApplication<br/>内置前缀剥离 + 安全链统一接管 + 进程内调用/事件"]
    MApp --> MPG["PostgreSQL 单库<br/>独立 flyway_schema_history_&lt;module&gt;"]
    MApp --> MRedis["Redis"]
    MApp -.->|"HA 必填"| MMinio["MinIO"]
  end

  subgraph Micro["三服务微服务形态"]
    GW["eagle-gateway-service :8080<br/>WebMVC 路由 / 限流 / 黑名单 / OpenAPI 聚合"]
    Auth["eagle-auth-service :9090<br/>OAuth2 + 账号 + Outbox"]
    Sys["eagle-system-service :8082<br/>9 模块 Spring Modulith"]
    GW --> Auth
    GW --> Sys
    Auth -->|"Outbox → RabbitMQ"| Sys
    Auth <-->|"/internal/** + OAuth2 CC"| Sys
  end
```

| 维度 | 单体 Lite | 单体 HA | 三服务微服务 |
|---|---|---|---|
| **部署进程** | `eagle-monolith-service` × 1 | `eagle-monolith-service` × ≥ 2 | `gateway` + `auth` + `system` |
| **必需中间件** | PostgreSQL + Redis | PostgreSQL + Redis + MinIO | PostgreSQL + Redis + Consul + RabbitMQ + MinIO |
| **跨服务调用** | 进程内直调 `DispatcherServlet` | 进程内直调 `DispatcherServlet` | `RestClient` + `@HttpExchange` + `client_credentials` |
| **跨服务事件** | 进程内 `InMemoryDomainEventPublisher` | 进程内 `InMemoryDomainEventPublisher` | Namastack Outbox → RabbitMQ |
| **定时任务** | `LocalXxlJobScheduler` 本地接管 | `LocalXxlJobScheduler` / XXL-JOB | XXL-JOB Admin 调度 |
| **典型适用** | 早期产品、私有化单机交付 | 中等流量、轻量高可用集群 | 多团队自治、独立扩缩容、全链路灰度 |

> 单体模式自动接管的 8 项底座机制（普通 JAR 资源隔离、嵌套启动类排除、去网关前缀剥离、统一安全链、多模块 Flyway、i18n 自动聚合等）详见 [eagle-monolith-service/README.md](../../eagle-services/eagle-monolith-service/README.md)。

---

## 四、仓库模块全景

### 1. 构建底座与可执行服务

| 模块 | 端口 / 注册名 | 核心职责 | 详细文档 |
|---|---|---|---|
| `eagle-bom` | — | 统一平台与第三方依赖版本对齐 | [Gradle 发布指南](../Gradle发布与使用指南.md) |
| `build-logic` | — | 4 个内部约定插件 + 3 个可发布插件 + `scaffoldService` / `scaffoldModule` / `exportProjectTemplate` | [新建项目与模块指南](../新建项目与模块指南.md) |
| `eagle-auth-service` | `:9090` / `auth` | OAuth2 授权中心（PKCE / 短信 / 微信 / Apple / 租户切换）、账号、黑名单、客户端管理 | [Auth README](../../eagle-services/eagle-auth-service/README.md) |
| `eagle-system-service` | `:8082` / `system` | 9 模块 Spring Modulith 业务单体（用户角色、多租户、字典、文件、日志、监控、消息、实时推送） | [System README](../../eagle-services/eagle-system-service/README.md) |
| `eagle-gateway-service` | `:8080` / `gateway-server` | WebMVC 网关：显式路由、CORS、租户头校验、IP 黑名单、多租户 Redis 限流、OpenAPI 聚合 | [Gateway README](../../eagle-services/eagle-gateway-service/README.md) |
| `eagle-monolith-service` | `:8080` | 单进程聚合启动壳（免网关、免 Consul、免 MQ） | [Monolith README](../../eagle-services/eagle-monolith-service/README.md) |
| `eagle-smoke-test` | — | Testcontainers 端到端冒烟（`smokeTest` / `monolithSmokeTest` / `monolithHaSmokeTest` / `failureSmokeTest`） | [测试与部署导航](05-deployment-and-ops.md) |

### 2. `eagle-system-service` 九大 Spring Modulith 模块

```mermaid
flowchart LR
  userrole["userrole<br/>用户 / 角色 / 授权快照"]
  tenant["tenant<br/>租户主数据 / 成员 / 邀请"]
  log["log<br/>操作日志 / 登录日志"]
  operations["operations<br/>看板 / 监控 / 在线会话"]
  message["message<br/>站内信 / 公告"]
  realtime["realtime<br/>STOMP WebSocket / 广播"]
  file["file<br/>文件元数据 / MinIO"]
  dictionary["dictionary<br/>数据字典"]
  base["base<br/>安全基线 / 死信存储"]

  userrole -->|"query / command / port"| tenant
  userrole -->|"query"| log
  userrole -->|"dead-letter"| base
  operations -->|"query"| userrole
  operations -->|"query"| log
  file -->|"query"| userrole
  file -->|"query"| tenant
  message -->|"query"| tenant
  realtime -->|"event / announcement-event"| message
  log -->|"dead-letter"| base
```

各模块精确的 `allowedDependencies` 与对外 `@NamedInterface` 见 [服务模块地图](../../eagle-services/docs/service-modules.md)。

---

## 五、15 个可复用 Starter 能力版图

| 分组 | Starter | 关键能力 |
|---|---|---|
| **基础与安全** | `common` · `resource-server` · `encrypt` · `audit-log` | 异常/错误码、`BaseEvent`、`LogMask`、灰度染色、JWT 资源服务器、AES-256 字段加密、`@AuditLog` |
| **数据与缓存** | `data-jpa` · `redis` · `id-generator` · `idempotency` | `BaseAggregateRoot` / `TenantBaseAggregateRoot`、Redisson 缓存与分布式锁、Snowflake/UUIDv7/TSID、`@Idempotent` |
| **通信与异步** | `restclient` · `amqp` · `outbox` · `scheduler` | `@HttpExchange` + OAuth2 内部取票、RabbitMQ 领域事件、Namastack Outbox、XXL-JOB 3.5 |
| **韧性与观测** | `resilience` · `tracing` · `openapi` | `@RateLimit` / Resilience4j、OpenTelemetry + Prometheus、SpringDoc 3.2 + AI 结构化契约元数据 |

完整选型套餐、配置前缀与 `USAGE.md` 索引请查阅 [Eagle Starter 集中索引](../EagleStarter集中索引.md)。
