# Eagle Cloud

<!-- fullstack:start -->
本仓库包含根目录的 Java 后端与 [web 前端](web/README.md)。两端独立构建和部署，共享接口快照与一次业务变更的 Git 历史。

首次运行 `make install-web`，随后可用 `make dev-web` 预览页面、`make api-check` 核对两端契约。真实网关启动、测试、发布和模板导出请看 [全栈开发指南](docs/fullstack.md)。
<!-- fullstack:end -->

基于 **DDD（领域驱动设计）+ 六边形架构 + Spring Modulith** 构建的 Spring Boot 模块化单体平台，为后续拆成微服务预留边界。

当前仓库版本 **`2.0.0-SNAPSHOT`**。平台拆成三个可执行服务：

- **eagle-auth-service** — OAuth2 授权服务器、账号生命周期、第三方登录、短信验证码
- **eagle-system-service** — 用户 / 角色 / 字典 / 日志 / 监控、文件、站内消息、公告
- **eagle-gateway-service** — API 网关（路由、CORS、Redis 限流、OpenAPI 聚合）

内置完整的 **OAuth2 授权服务器**、**RBAC**、多种登录方式（微信小程序 / App / PC 扫码 / H5、短信验证码、Apple），以及面向高并发的可复用 Starter。

## 新人 5 分钟上手指南

无论你是想直接体验三服务联调，还是基于这个底座新建业务微服务，推荐按以下顺序操作：

1. **先把基础平台跑起来**：见下方 [快速开始](#快速开始)（推荐用 `docker-compose.yml` 一键拉起中间件 + Gateway / Auth / System，或只起中间件后本机 `bootRun`）。
2. **基于底座开新项目或新模块**：完整操作见 [docs/新建项目与模块指南.md](docs/新建项目与模块指南.md) —— 整仓换标导出独立新项目用 [`exportProjectTemplate`](#作为独立项目模板导出整仓换标-exportprojecttemplate)，新增业务微服务用 [`scaffoldService`](#新建业务微服务脚手架-scaffoldservice)，已有服务内加有界上下文按 [新增业务模块](#新增业务模块) 操作。
3. **按需拼装可复用 Starter**：查阅 [`docs/EagleStarter集中索引.md`](docs/EagleStarter集中索引.md) 挑选 Starter（幂等、分布式 ID、分布式锁、限流熔断、Outbox、加密、审计等），开发规范与 AI 协作规则统一以 [`AGENTS.md`](AGENTS.md) 为入口。
4. **验收、压测、监控与上线**：
   - 运行 `./gradlew build jacocoTestCoverageVerification`，再执行下方单体和三服务两组容器验收。
   - 使用 [`perf/k6/`](#压测基线脚本perfk6) 对网关做基线、灰度与限流 429 压测；
   - 生产可通过 [`docker-compose.observability.yml`](#可观测性与链路追踪prometheus--grafana按需启用-tempo) 查看 Prometheus + Grafana 全景看板（可选 `--profile tracing` 启用 Tempo 链路追踪），或使用 [`deploy/helm/`](#kubernetes-部署deployhelm) 部署到 K8s 集群。

## 特性

- **DDD 分层** — `interfaces / application / domain / infrastructure` 四层分离，领域逻辑不依赖框架
- **六边形架构（Ports & Adapters）** — 跨域协作走 Port；拆服务时只替换基础设施实现
- **Spring Modulith 模块治理** — 编译期静态验证模块边界，杜绝循环依赖和非法跨模块访问
- **OAuth2 授权服务器** — Spring Authorization Server；授权码 + PKCE、刷新令牌、微信 / 短信 / Apple
- **RBAC** — 用户、角色、字典、操作日志、在线用户、黑名单
- **业务缓存** — Redis（Redisson）承载共享快照，Caffeine 只用于网关局部治理
- **API 网关** — Spring Cloud Gateway；Request ID 全链路注入、Redis 令牌桶限流、Consul 动态路由
- **统一异常体系** — 类型化异常 + `ErrorCode` 枚举 + 双语 i18n（`zh_CN` / `en`）
- **接口幂等** — `TOKEN` / `BUSINESS_KEY` / `RESULT_CACHE` 三种模式，注解驱动
- **分布式 ID** — Snowflake / UUID v7 / TSID / NanoId，以及订单号 / 支付单号语义生成
- **流量治理** — 网关 Redis 限流（集群级）+ `eagle-resilience-starter` 的 `@RateLimit`（单实例）
- **跨服务一致性** — 认证服务在业务事务内通过 Spring Modulith 将账号事件写入 Namastack Outbox，提交后由后台投递 RabbitMQ。发布失败必须重抛，禁止点对点 HTTP 兜底。接入与告警见 [Outbox Starter](eagle-starter/eagle-outbox-starter/USAGE.md)。
- **实时推送** — STOMP WebSocket + SSE，离线消息存储
- **容错弹性** — Resilience4J 熔断 / 重试 / 超时
- **字段级加密** — AES-256 JPA `AttributeConverter`，`@Convert` 渐进迁移
- **操作审计** — `@AuditLog`，AOP + 异步落表
- **全链路灰度 / 压测** — `X-Eagle-Gray` 染色标记透传 + `LoadBalancer` 按 Consul `metadata.gray` 灰度路由与基线隔离
- **GraalVM Native Image** — 实验性构建，日常 `./gradlew build` 跳过 AOT，生产按 JVM 验收

## 技术栈

| 类别 | 技术 | 版本 |
|---|---|---|
| 语言 | Java | 25 |
| 框架 | Spring Boot | 4.2.0 |
| 微服务 | Spring Cloud | 2026.0.0 |
| 模块治理 | Spring Modulith | 2.2.0 |
| ORM | Hibernate | 7.x（跟随 Boot） |
| 数据库 | PostgreSQL | 16 |
| 缓存 | Redis (Redisson) / 网关局部 Caffeine | 4.8.0 / 3.2.4 |
| 安全 | Spring Security + OAuth2 Authorization Server | — |
| 网关 | Spring Cloud Gateway | — |
| 注册 / 配置中心 | Consul | 1.20 |
| 消息队列 | RabbitMQ / Spring AMQP | 4.2 |
| 定时任务 | XXL-JOB | 3.5.0 |
| 对象存储 | MinIO | 9.0.4 |
| 实时推送 | STOMP WebSocket + SSE | — |
| 容错弹性 | Resilience4J | 2.4.0 |
| API 文档 | SpringDoc OpenAPI | 3.2.1 |
| 构建 | Gradle Wrapper（Groovy DSL） | 9.9.2 |

## 项目结构

```
eagle-cloud/
├── build-logic/                        # Gradle 插件 conventions、新服务脚手架（scaffoldService）与整仓模板导出（exportProjectTemplate）
├── deploy/
│   └── helm/                           # Kubernetes 通用服务 Helm Chart 与三服务 values
├── eagle-bom/                          # 依赖版本对齐
├── docs/
│   ├── contracts/                      # 跨服务集成事件与 /internal/** HTTP 契约
│   ├── 新建项目与模块指南.md              # 导出新项目、新建微服务与新增 Modulith 模块实操指南
│   ├── EagleStarter集中索引.md
│   └── Gradle发布与使用指南.md
├── perf/
│   └── k6/                             # 网关稳态 / 灰度 / 限流 k6 压测基线脚本
│
├── eagle-services/                     # 可执行服务
│   ├── eagle-auth-service/             # 认证服务（:9090）
│   ├── eagle-system-service/           # 系统服务（:8082）
│   ├── eagle-gateway-service/          # API 网关（:8080）
│   ├── eagle-smoke-test/               # 跨服务生产配置冒烟测试（Testcontainers）
│   ├── observability/                  # Prometheus / Grafana（可选 Tempo 链路追踪）数据源与预置看板
│   ├── Dockerfile                      # 统一多阶段构建镜像（JAR_FILE / SERVER_PORT 参数化）
│   ├── .env.dev.example                # 开发环境环境变量模板（全 Docker 网络）
│   ├── .env.prod.example               # 正式环境环境变量模板（全 Docker 网络）
│   ├── docker-compose.yml              # 开发环境：中间件 + 三服务（全栈一键启动）
│   ├── docker-compose.prod.yml         # 生产应用层
│   ├── docker-compose.observability.yml # 可选可观测性栈（默认 Prometheus + Grafana；--profile tracing 启用 Tempo）
│   ├── docker-compose.middleware.yml   # 生产中间件（Redis / Consul / RabbitMQ / MinIO）
│   └── docker-compose.pg.yml           # 自托管 PostgreSQL
│
└── eagle-starter/                      # 可复用 Starter（共 15 个）
    │
    │   # ── 基础与数据 ──
    ├── eagle-common-starter/           # 基类、异常、领域事件、i18n、灰度路由/标记、`@ApiDeprecation`
    ├── eagle-data-jpa-starter/         # JPA / Hibernate（审计、PostgreSQL）
    ├── eagle-redis-starter/            # Redis 缓存、分布式锁及限流
    ├── eagle-resource-server-starter/  # OAuth2 资源服务器 JWT 验证
    ├── eagle-restclient-starter/       # 同步 RestClient + @HttpExchange
    ├── eagle-tracing-starter/          # OpenTelemetry / OTLP / Prometheus 链路追踪
    ├── eagle-openapi-starter/          # SpringDoc OpenAPI（过滤 /internal/** 与弃用标注）
    │
    │   # ── 消息与任务 ──
    ├── eagle-amqp-starter/             # RabbitMQ（领域事件 / 重试 / DLQ）
    ├── eagle-outbox-starter/           # Namastack JDBC Outbox、记录保留与指标
    ├── eagle-scheduler-starter/        # XXL-JOB
    │
    │   # ── 高并发 ──
    ├── eagle-idempotency-starter/      # 接口幂等
    ├── eagle-id-generator-starter/     # 分布式 ID
    ├── eagle-resilience-starter/       # Resilience4J 熔断 / 重试 / 超时 / 限流
    │
    │   # ── 平台能力 ──
    ├── eagle-encrypt-starter/          # AES-256 字段加密
    └── eagle-audit-log-starter/        # @AuditLog 操作审计
```

Starter 场景速查与推荐组合见 [`docs/EagleStarter集中索引.md`](docs/EagleStarter集中索引.md)。

> 已移除的 Starter 见 [Starter 集中索引](docs/EagleStarter集中索引.md#已移除不要再引用)。

### Spring Modulith 模块划分

当前实际的 `@ApplicationModule` 声明（以各 `package-info.java` 为准）：

| 模块 | 所属服务 | allowedDependencies |
|---|---|---|
| `com.eagle.system.base` | eagle-system-service | `{}`（完全隔离，对外暴露 `dead-letter`） |
| `com.eagle.system.userrole` | eagle-system-service | `base::dead-letter`、`log::query`（对外暴露 `query`） |
| `com.eagle.system.operations` | eagle-system-service | `log::query`、`userrole::query` |
| `com.eagle.system.log` | eagle-system-service | `base::dead-letter`（对外暴露 `query`） |
| `com.eagle.system.dictionary` | eagle-system-service | `{}`（完全隔离） |
| `com.eagle.system.file` | eagle-system-service | `{}`（完全隔离） |
| `com.eagle.system.message` | eagle-system-service | `{}`（对外发布 `event`、`announcement-event`） |
| `com.eagle.system.realtime` | eagle-system-service | `message::event`、`message::announcement-event` |
| `com.eagle.auth.core` | **eagle-auth-service** | `{}`（完全隔离） |

**auth 已从模块化单体拆为独立服务。** system ↔ auth 走 HTTP client（`infrastructure/remote/` + `infrastructure/adapter/`）+ AMQP 集成事件，不再是 Named Interface。事件字段契约在 `docs/contracts/`，由双方各自声明消息类，靠 JSON 字段名兼容。

模块内协作通过 **领域事件** 异步解耦，跨模块同步读通过 **上游 OHS（`@NamedInterface`）+ 下游 ACL（`domain/port/` + `infrastructure/adapter/`）** 隔离。边界由 `ModulithArchitectureTest`（模块间）+ `LayeredArchitectureTest`（模块内 DDD 四层）双重静态验证。

### DDD 分层

```
{module}/
├── interfaces/             # REST Controller + record DTO（Request.toCommand/toQuery、Response.of）
├── application/            # 用例编排、事务边界、应用层 command / dto（严禁反向依赖 interfaces）
├── domain/                 # 聚合根、实体、仓储接口、领域事件、Port
└── infrastructure/         # JPA、远程调用、MQ、缓存、安全、配置
```

依赖方向（单向）：`interfaces → application → domain ← infrastructure`

## 高并发 Starter 速览

### eagle-idempotency-starter — 接口幂等

```java
@PostMapping("/orders")
@Idempotent(mode = IdempotencyMode.TOKEN)
public OrderResponse createOrder(@RequestBody CreateOrderRequest req) { ... }

@Idempotent(mode = IdempotencyMode.BUSINESS_KEY, key = "#req.orderNo")
public void payOrder(@RequestBody PayRequest req) { ... }

@Idempotent(mode = IdempotencyMode.RESULT_CACHE, tokenHeader = "X-Idempotency-Key")
public Receipt submit(@RequestBody Submission req) {
    return submissions.createOrReadOriginal(req);
}
```

TOKEN 模式先通过 `GET /idempotency/token` 申请一次性令牌。RESULT_CACHE 由已认证调用方提供稳定的请求令牌，同租户、主体、方法和令牌只回放参数摘要一致的已完成结果。正在处理、参数不一致或结果无法确认时返回 409。跨缓存过期或丢失的写入须依赖数据库唯一键和原回执。详见[幂等接入约束](.agents/skills/eagle-cloud/references/idempotency.md#结果回放边界)。

### eagle-id-generator-starter — 分布式 ID

```java
private final IdGeneratorFacade idGen;

long orderId   = idGen.snowflakeId();
String orderNo = idGen.orderNo("ORD");   // ORD20260430123456789
String payNo   = idGen.payNo();          // PAY...
String refundNo = idGen.refundNo();      // RFD...
```

### eagle-resilience-starter — 限流 / 熔断

`@RateLimit` 取代已移除的 Sentinel。限流是**单实例**计数；集群级限流放在网关 Redis 令牌桶。

```java
@RateLimit(resource = "createOrder", qps = 100)
public OrderResponse createOrder(...) { ... }

@RateLimit(qps = 10, behavior = RateLimitBehavior.QUEUEING, maxQueueingTimeMs = 1000)
public void sendSms(String phone) { ... }
```

触发限流返回 HTTP 429。不再提供 `WARM_UP`。

### 文件管理与实时推送

`eagle-system-service` 的 `file` 模块管理业务文件，通过本地存储或 MinIO 保存内容。
`realtime` 模块通过 `/system/ws-stomp` 提供 STOMP 长连接和 Redis 跨实例投递。
接入方式见 [WebSocket API](eagle-services/eagle-system-service/docs/websocket-api.md)。

## 快速开始

### 环境要求

- **Java 25**（推荐 [SDKMAN](https://sdkman.io/) 或 [Eclipse Temurin](https://adoptium.net/)）
- 仓库通过 **Gradle Wrapper** 固定构建版本
- Docker Engine + Docker Compose v2（全栈服务统一在 `eagle-network` 内通过服务名通信）

仓库仅提交无密模板 [`eagle-services/.env.dev.example`](eagle-services/.env.dev.example) 与 [`eagle-services/.env.prod.example`](eagle-services/.env.prod.example)，真实 `.env.dev` / `.env.prod` 已被 `.gitignore` 忽略。开发全栈默认由 `.env.dev` 注入全部现役环境变量（Consul 仅做服务发现，零前置手工步骤）；正式环境开启 Consul ACL 与配置导入，既支持通过 `.env.prod` 走 Docker 网络部署，也支持将业务配置集中托管到 Consul KV（详见 [`eagle-services/docs/consul-config.md`](eagle-services/docs/consul-config.md)）。

auth 与 system 的内部 HTTP 调用使用 OAuth2 客户端凭据。部署时为 `EAGLE_AUTH_TO_SYSTEM_SECRET`、`EAGLE_SYSTEM_TO_AUTH_SECRET` 分别生成独立的随机密钥，通过服务环境或各自的 Consul KV 注入。auth 需要两项来校验客户端，system 只需要后一项。两端的 `EAGLE_OAUTH_ISSUER` 必须与签发值一致；同机 Docker 网络下 `EAGLE_OAUTH_TOKEN_URI` / `EAGLE_OAUTH_JWK_SET_URI` 可直连 `http://auth:9090/...`，跨机生产应指向两端可访问、受 TLS 保护的内部入口。由共享令牌版本升级时，先准备配置，再在同一发布窗口切换两端，混用新旧实例会导致内部请求鉴权失败。

### 方式一：Docker Compose 一键启动（开发环境，推荐）

在 `eagle-services/` 下基于 `.env.dev` 一键启动 PostgreSQL + Redis + Consul + RabbitMQ + 三个应用：

```bash
./gradlew stageBootJar
cd eagle-services
cp -n .env.dev.example .env.dev
docker compose --env-file .env.dev up -d --build
```

| 服务 | 端口 | 说明 |
|---|---|---|
| PostgreSQL | 5432 | 库：`eagle_system` / `eagle_auth` |
| Redis | 6379 | 缓存 / 网关限流 / Token 黑名单 |
| Consul | 8500 | 注册中心（dev 默认关闭 ACL 与 KV，按需开启） |
| RabbitMQ | 5672 / 15672 | AMQP + 管理台 |
| auth | 9090 | 认证服务（JDWP `5105`） |
| system | 8082 | 系统服务（JDWP `5106`） |
| gateway | 8080 | API 网关入口（JDWP `5107`） |

对外统一走网关：

- **Swagger UI（聚合）** — http://localhost:8080/swagger-ui.html
- **OAuth2 Token** — http://localhost:8080/oauth2/token
- **OAuth2 Authorize** — http://localhost:8080/oauth2/authorize
- **JWK Set** — http://localhost:8080/oauth2/jwks
- **WebSocket / STOMP** — `ws://localhost:8080/system/ws-stomp`
- **Consul UI** — http://localhost:8500
- **RabbitMQ 管理台** — http://localhost:15672

### 方式二：本机跑服务，中间件用开发环境

`local` profile 默认把数据源 / Redis / RabbitMQ 指到开发机公网地址，凭据从开发环境 Consul KV 读取，**本机不注册进 Consul**（避免把死实例挂到 dev 网关）。

```bash
export CONSUL_TOKEN=<只读 config/ 前缀的 service token>
./gradlew :eagle-services:eagle-auth-service:bootRun --args='--spring.profiles.active=local'
./gradlew :eagle-services:eagle-system-service:bootRun --args='--spring.profiles.active=local'
./gradlew :eagle-services:eagle-gateway-service:bootRun --args='--spring.profiles.active=local'
```

未提供 token 时 `optional:consul:` 会静默跳过，auth 会在缺 `EAGLE_ADMIN_PASSWORD` 时启动失败。

连本机 compose 中间件时，额外覆盖地址：

```bash
export LOCAL_DB_HOST=localhost LOCAL_REDIS_HOST=localhost LOCAL_RABBITMQ_HOST=localhost
```

> `local` 若连接共享开发库，可设置 `SPRING_FLYWAY_ENABLED=false`，仅校验已应用的表结构。

### 方式三：只起中间件，本机跑应用

```bash
cd eagle-services
docker compose -f docker-compose.yml up -d postgres redis consul rabbitmq
# 再按方式二启动三个 bootRun，并把 LOCAL_* 指到 localhost
```

生产按[双机 Compose 部署手册](eagle-services/docs/production-compose.md)准备镜像摘要、共享中间件、MinIO、签名密钥和前置负载均衡。每台应用机各运行一套三服务，独立验收中间件恢复能力。

## Profile

| Profile | 数据源 | 缓存 | 注册 / 配置 | 适用场景 |
|---|---|---|---|---|
| `local` | 覆盖为可达地址（默认开发机公网，可改 localhost） | Redis | Consul KV 开、discovery 关 | 本机开发，复用远程中间件 |
| `dev` | PostgreSQL（容器名 / KV） | Redis | Consul 注册 + KV | 开发环境 compose |
| `prod` | PostgreSQL | Redis | Consul 注册 + KV | 生产；`ddl-auto=validate`，Swagger 关闭 |

基线 `application.yml` 的安全默认是生产口径（`validate` / 不打 SQL / health 不暴露细节）。`dev` / `local` 再显式打开调试便利。

## PostgreSQL 空库初始化

开发 Compose 在首次初始化 PostgreSQL 数据卷时创建 `eagle_system` 和 `eagle_auth`。使用独立 PostgreSQL 时，可用具备建库权限的账号运行 [建库脚本](eagle-services/postgres-init/init-databases.sql)，或为两个服务分别创建空库并配置连接。

Auth 和 System 启动时从各自的 `db/migration` 目录执行 Flyway 迁移，Hibernate 随后通过 `ddl-auto: validate` 校验映射。Auth 的 OAuth2 表也在迁移内。基线面向空库，历史库需单独评估迁移。

## OAuth2 认证

项目内置 OAuth2 授权服务器（在 **auth-service**，不再在 system）。默认客户端：

| 客户端 | Client ID | 授权类型 | 说明 |
|---|---|---|---|
| Web 前端 | `eagleWeb` | `authorization_code`（必须 PKCE）、`refresh_token`、`wechat_mini_program`、`sms_code` | 公开客户端 |
| App | `eagleApp` | `refresh_token`、`sms_code`、`wechat_app`、`wechat_mini_program`、`apple_app` | 公开客户端 |

| 配置项 | 值 |
|---|---|
| Access Token 有效期 | 1 小时 |
| Refresh Token 有效期 | 30 天 |
| Scopes | `openid`、`profile`、`email`、`address`、`phone` |

机器客户端通过 OAuth 客户端管理接口登记，使用标准 `client_credentials` 与 `scope`。

第三方登录通过 Consul KV / 环境变量配置：

- 微信小程序 — `WECHAT_MINI_APP_ID` / `WECHAT_MINI_APP_SECRET`
- 微信 App — `WECHAT_APP_APP_ID` / `WECHAT_APP_APP_SECRET`
- 微信 PC 扫码 — `WECHAT_WEB_APP_ID` / `WECHAT_WEB_APP_SECRET`
- 微信 H5 — `WECHAT_MP_APP_ID` / `WECHAT_MP_APP_SECRET`
- 短信 — 由 auth-service 直接对接，不再经过已移除的 `eagle-notification-starter`

## 常用命令

```bash
# 构建
./gradlew build
./gradlew clean build

# CI 构建与各模块覆盖率门禁
./gradlew build jacocoTestCoverageVerification stageBootJar

# 测试
./gradlew test
./gradlew :eagle-services:eagle-system-service:test
./gradlew :eagle-services:eagle-auth-service:test
./gradlew :eagle-services:eagle-gateway-service:test

# 架构验证（PR 前必须通过）
./gradlew :eagle-services:eagle-system-service:test --tests "*ModulithArchitectureTest"
./gradlew :eagle-services:eagle-auth-service:test --tests "*ModulithArchitectureTest"

# 刷新事件契约样例
./gradlew :eagle-services:eagle-auth-service:updateEventContracts

# 生成新微服务脚手架 & 校验脚手架模板
./gradlew scaffoldService -Pname=order -Pport=8083 -PmgmtPort=18083 -PerrorCodeBase=50000 -Pfeatures=jpa,redis,amqp
./gradlew verifyServiceTemplate

# 导出独立换标新项目 & 校验整仓项目模板
./gradlew exportProjectTemplate --brand=nova --target=../nova-cloud --init-git
./gradlew verifyProjectTemplate

# 网关压测基线（需本机或容器运行 k6）
k6 run perf/k6/gateway-baseline.js

# 运行服务
./gradlew :eagle-services:eagle-auth-service:bootRun
./gradlew :eagle-services:eagle-system-service:bootRun
./gradlew :eagle-services:eagle-gateway-service:bootRun

# 发布 starter / BOM 到本机 Maven
./gradlew publishToMavenLocal

# GraalVM Native Image（需显式开启 -Peagle.native=true 启用 AOT）
./gradlew -Peagle.native=true :eagle-services:eagle-auth-service:nativeCompile
```

[CI 工作流](.github/workflows/ci.yml) 在全量构建与覆盖率校验后分别执行以下任务。两种模式使用独立数据库，复用同一组多租户用例。默认 `check` 只编译和静态检查冒烟测试。

```bash
./gradlew :eagle-services:eagle-smoke-test:monolithSmokeTest
./gradlew :eagle-services:eagle-smoke-test:smokeTest
```

单体任务使用打包后的单体应用、PostgreSQL 和 Redis。三服务任务还启动 RabbitMQ、Consul、MinIO、模拟短信网关和两组三服务容器，验证 PKCE 跨实例登录、短信单次消费、共享文件、会话撤销、故障摘除、账号注册消息重试与重复投递。历史库用例以提交 `2dbaba17` 为基线，验证 Auth V2 升级后保留账号和 OAuth2 会话，校验 System V1 历史与用户角色关联。

两组报告位于 `eagle-services/eagle-smoke-test/build/reports/tests/` 下各自的任务目录。多租户用例在输出中记录 A05 采样，`sentMs` 和 `receivedMs` 分别是从管理操作成功到发出探测请求、收到响应的毫秒数。三服务直接逐个检查 System 实例，避免网关负载均衡掩盖副本差异。

### 发布验收

镜像入库、预发和灰度由部署平台执行。

1. 对待发布提交执行完整 CI。涉及存量数据库迁移时，在预发用当前线上版本对应的脱敏快照再验证一次。
2. 在预发部署待上线的 Auth、System 和 Gateway 镜像，记录镜像摘要，并验证经 Gateway 的登录、授权和会话撤销。灰度与全量使用这些镜像摘要。
3. 按部署平台的灰度策略放量。开始前确定登录成功率、错误率和延迟的阈值与观察窗口，越过阈值时停止放量，并按该版本的发布预案回滚。涉及数据库迁移时，先确认旧版应用与升级后的库结构兼容。

## API 网关

网关基于 **Spring Cloud Gateway Server WebMVC**（Servlet + 虚拟线程），只做 **路由 + 流量治理**。JWT 验签与用户身份提取由下游 `eagle-resource-server-starter` 负责。

核心能力：

- **请求增强** — `RequestEnrichmentFilter` 注入 `X-Request-Id`、`X-Real-IP` 及安全响应头
- **IP 黑名单** — `GatewayIpBlacklistFilter` 支持静态 + Redis Set 热更新黑名单（Caffeine 短 TTL 缓存）
- **内部路径拦截** — `InternalPathBlockingFilter` 拒绝外部访问任何含 `/internal/` 的路径及下游 `/actuator/**`
- **请求日志** — `RequestLoggingFilter` 回写 `X-Trace-Id` 响应头并记录方法、路径、状态码、耗时与 `traceId`
- **Redis 限流** — `GatewayRateLimitFilter` 基于 Redis 原子令牌桶支持 `IP` / `USER` / `API_KEY` / `GLOBAL` 多维度限流与 Redis Hash 动态覆盖
- **灰度染色** — `PressureTestFilter` + `GrayRoutingServiceInstanceListSupplier` 按 `X-Eagle-Gray` 与 Consul `metadata.gray` 分流
- **显式路由 + WebSocket** — 显式映射 `/auth/**`、`/system/**`、OAuth2 规范路径与 `/system/ws-stomp`
- **OpenAPI 聚合** — 按实例 metadata `spring-doc` 动态注册文档组并重写 `servers`
- **统一错误响应** — `GatewayExceptionHandler` + `GatewayFallbackController` 输出含 `requestId` 的标准 `ErrorResult` JSON

服务间调用走 `lb://{service-id}/internal/...`，不经网关。

详细配置见 [`eagle-services/eagle-gateway-service/README.md`](eagle-services/eagle-gateway-service/README.md)。

## 新建业务微服务（脚手架 `scaffoldService`）

底座通过 `build-logic` 提供可发布的 Gradle 构建插件与标准微服务生成器（`scaffoldService`），确保新服务一出生即满足全套工程与安全基线（完整参数与接入步骤见 [docs/新建项目与模块指南.md](docs/新建项目与模块指南.md)）。

### 同仓新增微服务

```bash
# 生成到 eagle-services/eagle-order-service，再按输出接入清单加入根 settings.gradle
./gradlew scaffoldService \
  -Pname=order \
  -Pport=8083 \
  -PmgmtPort=18083 \
  -PerrorCodeBase=50000 \
  -Pfeatures=jpa,redis,amqp
```

### 独立业务仓库接入

若业务仓库独立于本仓库之外：

```bash
# 1. 先在本仓库发布 Gradle 插件与 BOM / Starter 到本机 Maven（或 Nexus 私服）
./gradlew -p build-logic publishToMavenLocal
./gradlew publishToMavenLocal

# 2. 生成独立微服务目录
./gradlew scaffoldService \
  -Pmode=standalone \
  -PtargetDir=../ease-mind/ease-order-service \
  -Pgroup=com.easemind \
  -PbasePackage=com.easemind.order \
  -Pname=order \
  -Pport=8083 \
  -PmgmtPort=18083 \
  -Pfeatures=jpa,redis,amqp
```

- **可用特性 `-Pfeatures`**：`jpa`、`redis`、`amqp`、`outbox`、`resilience`、`scheduler`、`idempotency`、`id-generator`、`encrypt`、`audit-log`（可逗号组合）。
- **自动生成内容**：DDD 四层骨架、`@ApplicationModule` + `ModulithArchitectureTest` + `LayeredArchitectureTest` + `ProfileConfigurationTest`、Flyway 基线脚本、`application.yml` / `local` / `dev` / `prod`（含隔离管理端口、ECS JSON 日志、OTLP 与 Consul `metadata.gray`）。
- **模板防漂移守护**：随时运行 `./gradlew verifyServiceTemplate` 验证生成模板仍可通过最新 Checkstyle、NullAway、ArchUnit 与 Modulith 检查。

## 作为独立项目模板导出（整仓换标 `exportProjectTemplate`）

如需基于本仓库开启一套**完全独立、全仓去 `eagle` 化**的新项目（包名、模块、Gradle 插件 ID、配置前缀、环境变量、Docker/Helm、文档与 AI 规则同步重写）：

```bash
# 最简用法（自动推导 group=com.nova、repoName=nova-cloud、displayName="Nova Cloud"、domain=nova.com）
./gradlew exportProjectTemplate --brand=nova --target=../nova-cloud --init-git

# 完整覆写用法（支持多级包名与自定义仓库/域名）
./gradlew exportProjectTemplate \
  --brand=novapay \
  --group=io.acme.novapay \
  --repo-name=nova-pay-cloud \
  --display-name="Nova Pay Cloud" \
  --domain=novapay.io \
  --target=../nova-pay-cloud \
  --init-git \
  --force
```

- **可用参数**（亦支持 `-Pkey=value`）：`--brand`（必填，小写字母数字单段）、`--target`（必填，目标目录）、`--group`、`--repo-name`、`--display-name`、`--domain`、`--init-git`、`--force`。
- **安全与门禁**：基于 `git ls-files` 干净导出（自动跳过 `.git`、`.gradle`、`build/`、`gradle.properties`、`.env`），保护二进制文件并重绘 `banner.txt`，导出后自动执行全仓零残留审计；生产部署前请记得替换开发态 `jwt-keystore.p12`。
- **模板防漂移验证**：运行 `./gradlew verifyProjectTemplate` 可将当前仓库导出为多级包名测试项目并自动校验零残留及全量 `build-logic test`、`verifyServiceTemplate`、`checkstyleMain test`。

## 可观测性与链路追踪（Prometheus + Grafana，按需启用 Tempo）

三服务在 `prod` profile 下统一采用**业务端口与管理端口隔离**、**ECS 结构化 JSON 日志**与 **OpenTelemetry（OTLP）链路追踪**：

| 服务 | 业务端口 | 隔离管理端口（仅供内网监控） | Prometheus 指标路径 |
|---|---|---|---|
| `eagle-gateway-service` | `:8080` | `:18080` | `/actuator/prometheus` |
| `eagle-auth-service` | `:9090` | `:19090` | `/actuator/prometheus` |
| `eagle-system-service` | `:8082` | `:18082` | `/actuator/prometheus` |

- **全链路上下文透传**：`eagle-tracing-starter` 基于 W3C TraceContext 跨 HTTP（`eagle-restclient-starter`）和 RabbitMQ（`eagle-amqp-starter`）透传 `traceId` / `spanId`；`@Async` 异步线程由 `EagleContextPropagatingTaskDecorator` 自动延续 MDC、Trace 上下文与 `X-Eagle-Gray` 灰度标签。
- **按需启用 OTLP 导出**：注入环境变量 `EAGLE_TRACING_OTLP_ENDPOINT=http://tempo:4318/v1/traces` 即可向 Tempo / OTel Collector 上报 Span（未配置或为空时不启用，生产默认采样率 `0.1`）。
- **启动可观测性栈**。请先在仓库外的 `runtime.env` 注入 `GRAFANA_ADMIN_PASSWORD`。监控端口仅绑定本机，按需通过受控隧道访问。
  ```bash
  cd eagle-services
  # 默认轻量模式（Prometheus + Grafana，2 容器）
  docker compose -f docker-compose.prod.yml -f docker-compose.observability.yml --env-file /etc/eagle/runtime.env up -d

  # 需要跨服务分布式链路追踪时按需启用 Tempo（+1 容器）
  docker compose -f docker-compose.prod.yml -f docker-compose.observability.yml --profile tracing --env-file /etc/eagle/runtime.env up -d
  ```
  - **Grafana**：`http://localhost:3000`（已预置 Prometheus、Tempo 数据源与全景看板 `Eagle Cloud 微服务全景监控看板`；飞书/钉钉/企微/Webhook 告警通知直接在 Grafana `Alerting -> Contact points` 配置）
  - **Prometheus**：`http://localhost:9091`（已加载核心告警规则 `alerts.yml` 与 Outbox 规则 `eagle-outbox.rules.yml`）

## 全链路灰度、内部契约与 API 版本治理

- **全链路灰度路由**：
  - 入口携带请求头 `X-Eagle-Gray: canary` → `PressureTestFilter` 校验白名单后写入线程上下文与 MDC `gray` → `RestClient` 自动透传至下游 → `GrayRoutingServiceInstanceListSupplier` 按 Consul `metadata.gray`（通过环境变量 `EAGLE_GRAY_TAG` 设置）精准路由；无匹配的灰度节点时回落基线实例，正常流量严格隔离灰度节点。
- **API 版本与弃用治理**：
  - 对准备下线的旧接口或控制器标注 `@ApiDeprecation(since = "1.2.0", sunset = "2026-07-01", replacement = "/api/v2/...")`，运行时由 `ApiDeprecationInterceptor` 自动返回标准 `Deprecation: true`、`Sunset`、`Link` 响应头，Swagger/OpenAPI 同步标为已弃用并展示迁移提示。
- **内部接口（`/internal/**`）安全与契约守护**：
  - 网关通过 `InternalPathBlockingFilter` 统一拒绝外部访问任何 `/internal/**` 路径；`eagle-openapi-starter` 默认从对外 Swagger 文档剔除 `/internal/**`。
  - 服务间同步内部 HTTP 契约样本集中维护在 [`docs/contracts/internal/`](docs/contracts/internal/README.md)，由 `eagle-auth-service` 与 `eagle-system-service` 两侧的 `InternalApiContractTest` 双向校验兼容性。

## 压测基线脚本（`perf/k6/`）

> 该目录**独立于 Java 构建流程**，专门用于在开发或预发环境中对网关与下游链路做性能基线与治理规则（限流/灰度/拦截）验收，不影响日常 `./gradlew build`。

| 脚本 | 场景说明 | 核心验收指标 |
|---|---|---|
| [`gateway-baseline.js`](perf/k6/gateway-baseline.js) | 网关稳态爬坡压测（爬坡至 30 VU） | 验证 `/actuator/health`、OIDC Discovery、`/internal/**` 外部 403 拦截与可选已鉴权业务请求；SLO：`p(95) < 200ms`、`p(99) < 500ms`、错误率 `< 1%` |
| [`gray-routing-smoke.js`](perf/k6/gray-routing-smoke.js) | 基线 vs 灰度双通道对照探测 | 同时压测普通请求与携带 `X-Eagle-Gray` 请求，核验 `X-Request-Id`、`X-Trace-Id` 与双通道成功率 |
| [`rate-limit-stress.js`](perf/k6/rate-limit-stress.js) | 边缘 Redis 令牌桶限流冲击（40 RPS） | 验证高并发冲击 `/login`（或自定义 `TARGET_PATH`）能触发 HTTP `429` 并返回标准 `ErrorResult` JSON |

执行方式（本机安装 `k6` 或直接用 Docker，详见 [`perf/k6/README.md`](perf/k6/README.md)）：

```bash
# 本机 k6 执行稳态压测
k6 run perf/k6/gateway-baseline.js

# 挂载目录通过 Docker 零依赖执行限流验证
docker run --rm --network host -v "$PWD/perf/k6:/scripts:ro" grafana/k6 run /scripts/rate-limit-stress.js
```

> ⚠️ **安全提示**：严禁直接对生产环境运行 `rate-limit-stress.js` 或未协调的高并发脚本。

## Kubernetes 部署（`deploy/helm/`）

> 该目录**独立于 Docker Compose**，为需要部署到 **Kubernetes 集群** 的团队提供通用的 Helm Chart（如果当前仅使用 Docker Compose，可忽略本目录）。

目录结构与内置生产基线：

- **通用 Chart [`deploy/helm/eagle-service/`](deploy/helm/eagle-service/Chart.yaml)**：Gateway、Auth、System 及通过 `scaffoldService` 新建的服务均可复用同一套模板：
  - **端口与探针隔离**：`livenessProbe` / `readinessProbe` 与可选 Prometheus `ServiceMonitor` 均指向独立 `management` 端口，公网 Ingress 仅转发业务 `http` 端口；
  - **弹性与高可用**：内置 `HorizontalPodAutoscaler`（CPU 自动扩缩容）与 `PodDisruptionBudget`；
  - **安全上下文**：强制 `runAsNonRoot: true`、`allowPrivilegeEscalation: false`、Drop ALL Capabilities；
  - **灰度部署开关**：通过 `--set grayTag=canary` 一键注入 `EAGLE_GRAY_TAG` 环境变量与 Pod 标签。
- **服务差异配置**：[`values-gateway.yaml`](deploy/helm/values-gateway.yaml)、[`values-auth.yaml`](deploy/helm/values-auth.yaml)（含 Secret 挂载外部 JWT 密钥库示例）、[`values-system.yaml`](deploy/helm/values-system.yaml)。

常用部署命令（详见 [`deploy/helm/README.md`](deploy/helm/README.md)）：

```bash
helm upgrade --install eagle-gateway ./deploy/helm/eagle-service \
  -f ./deploy/helm/values-gateway.yaml \
  --set tracing.otlpEndpoint=http://tempo.observability:4318/v1/traces

helm upgrade --install eagle-system ./deploy/helm/eagle-service \
  -f ./deploy/helm/values-system.yaml
```

## CI / CD 流水线

- **持续集成（[`.github/workflows/ci.yml`](.github/workflows/ci.yml)）**：
  - `build-and-smoke` 依次验证构建逻辑、服务模板、全仓构建、覆盖率以及单体和三服务的生产配置冒烟测试。
  - `security-scan`：运行 Trivy 扫描仓库依赖漏洞（`vuln`）、误提交凭据（`secret`）与配置缺陷（`misconfig`）。
- **版本发布（[`.github/workflows/release.yml`](.github/workflows/release.yml)）**：
  - 推送 `v*.*.*` Tag 或手动触发时，自动执行 `build-logic` 与 BOM/Starter 的 Nexus 发布（配置对应 Secrets 时激活），并阶段构建打包三服务镜像推送至 GHCR。

## 资源服务器依赖选择

`eagle-resource-server-starter` 只提供 OAuth2 JWT 资源服务器能力，不替业务应用选择 Web 栈。**全仓已统一采用 Servlet / Spring MVC + 虚拟线程（禁止引入 WebFlux / Reactor 依赖）**。公开路径写在 yml `eagle.resource-server.permit-paths`，不要写 `@PreAuthorize("permitAll()")`。

```gradle
dependencies {
    implementation platform('com.eagle:eagle-bom')
    implementation 'com.eagle:eagle-resource-server-starter'
    implementation 'org.springframework.boot:spring-boot-starter-webmvc'
    implementation 'com.eagle:eagle-openapi-starter'
    implementation 'org.springdoc:springdoc-openapi-starter-webmvc-ui'
    implementation 'com.eagle:eagle-data-jpa-starter'
    implementation 'com.eagle:eagle-redis-starter'
    implementation 'com.eagle:eagle-tracing-starter'
}
```

```yaml
spring:
  security:
    oauth2:
      resourceserver:
        jwt:
          jwk-set-uri: ${AUTH_SERVER_JWK_SET_URI:http://localhost:9090/oauth2/jwks}

eagle:
  resource-server:
    permit-paths:
      - /public/**
      - /actuator/health
      - /actuator/info
```

推荐配 `jwk-set-uri`（懒加载）。`issuer-uri` 启动时会立刻拉 OIDC discovery，auth 未就绪会启动失败。

## 开发指南

### 新增业务模块

在已有服务（如 `eagle-system-service`）中新增有界上下文时，完整骨架与检查清单见 [docs/新建项目与模块指南.md](docs/新建项目与模块指南.md#三在现有服务内创建新业务模块spring-modulith-模块)，核心步骤：

1. 在对应服务包下创建模块目录，遵循单向分层 `interfaces -> application -> domain <- infrastructure`（每个生产子包加 `@NullMarked` `package-info.java`，`application` 严禁依赖 `interfaces.dto`）。
2. 在模块根包创建 `package-info.java`，声明 `@ApplicationModule(displayName = "...", allowedDependencies = {})`。
3. 仅在需要对外暴露只读查询或领域事件的子包加 `@NamedInterface`；下游统一通过 `domain/port/` + `infrastructure/adapter/` 防腐接入。
4. 生产 `interface` 及方法写中文 Javadoc、`interfaces.dto` 顶层用 `record`，同步补齐 Flyway 脚本与双语 i18n 文案。
5. 运行对应服务的 `checkstyleMain`、`*ModulithArchitectureTest`、`*LayeredArchitectureTest` 与 `jacocoTestCoverageVerification`。

跨服务协作只允许：异步写走 `registerEvent()` + Outbox → RabbitMQ，同步读走 `/internal/**` + 各域自有 `infrastructure/remote/` ACL。

### 新增错误码

在对应域的 `ErrorCode` 枚举中加常量，并同步双语消息文件（`messages_zh_CN.properties` / `messages_en.properties`）。业务域新号段用 **50000–89999**，不要复用已占用号段（见 `AGENTS.md` 索引的 `03-api-error.md`）。

```java
throw OrderErrorCode.ORDER_ITEM_LIMIT_EXCEEDED.toDomainException();    // 400
throw OrderErrorCode.ORDER_NOT_FOUND.toNotFoundException();            // 404
throw OrderErrorCode.ORDER_DUPLICATE.toConflictException();            // 409
throw PaymentErrorCode.GATEWAY_ERROR.toServiceException(cause);        // 500
```

资源不存在必须用 `toNotFoundException()`，不要一律 `DomainException`。

### AI 开发规范

Codex、Antigravity 等支持 `AGENTS.md` 与 `.agents/skills/` 标准的 AI 编程工具共用同一套规则，无需装插件：

- `AGENTS.md` — 项目根规则入口（核心服务与 `eagle-starter/` 下另配有轻量目录级 `AGENTS.md`）
- `.agents/rules/` — 按场景按需读取的规则真源
- `.agents/skills/eagle-cloud/` — 统一 Skill，按任务加载 `references/*.md`

## 相关文档

| 文档 | 内容 |
|---|---|
| [新建项目与模块指南](docs/新建项目与模块指南.md) | 整仓导出新项目、脚手架建新服务与服务内新增 Modulith 模块实操指南 |
| [服务模块地图与工程门禁](eagle-services/docs/service-modules.md) | 服务模块划分、`eagle-monolith-service` 与静态质量门禁 |
| [eagle-auth-service/README.md](eagle-services/eagle-auth-service/README.md) | 认证服务、OAuth2、第三方登录 |
| [eagle-system-service/README.md](eagle-services/eagle-system-service/README.md) | 系统服务、RBAC、消息、文件 |
| [eagle-gateway-service/README.md](eagle-services/eagle-gateway-service/README.md) | 网关路由、限流、OpenAPI 聚合 |
| [eagle-monolith-service/README.md](eagle-services/eagle-monolith-service/README.md) | 单体聚合启动壳、多模块 Flyway、i18n 自动合并与接入清单 |
| [production-compose.md](eagle-services/docs/production-compose.md) | 多机生产部署、故障演练与回退 |
| [consul-config.md](eagle-services/docs/consul-config.md) | Consul KV 布局与 ACL |
| [内部 HTTP API 契约](docs/contracts/internal/README.md) | `/internal/**` 跨服务同步接口契约台账 |
| [EagleStarter集中索引.md](docs/EagleStarter集中索引.md) | Starter 场景速查 |
| [Gradle发布与使用指南.md](docs/Gradle发布与使用指南.md) | BOM / Starter 发布 |
| [rabbitmq-dlq-policy.md](docs/rabbitmq-dlq-policy.md) | 死信策略 |
| [k6 压测基线说明](perf/k6/README.md) | 网关稳态、灰度分流与限流 429 压测脚本 |
| [Kubernetes Helm 部署说明](deploy/helm/README.md) | 通用 K8s Helm Chart 与灰度部署指南 |

## License

[Apache License 2.0](LICENSE)
## 平台演进回归

参阅 [P2 操作指南](docs/architecture/P2-操作指南.md) 了解生命周期、邀请、数据范围、稳定分页、归档策略、日志参考栈及模板门禁。跨域写入依据 [架构规则](.agents/rules/02-architecture.md) 和 [事件可靠性决策](docs/adr/0006-event-reliability.md)，缓存以 [缓存决策](docs/adr/0008-cache-infrastructure.md) 为准。
