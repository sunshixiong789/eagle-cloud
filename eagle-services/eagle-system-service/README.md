# eagle-system-service

Eagle 平台**系统服务**：用户 / 角色 / 字典 / 日志 / 监控、文件元数据、站内消息与公告。OAuth2 授权服务器已拆到独立的 `eagle-auth-service`，本服务是纯资源服务器。

Consul 注册名 **`system`**。compose 默认监听 `:8082`；基线 yml 未注入 `SERVER_PORT` 时是 `:80`。

## 定位

- **系统管理**：用户与角色管理
- **运维**：看板统计、服务状态、在线用户管理
- **日志**：登录事件和操作审计落库、查询、导出与清理
- **字典**：字典与字典项管理
- **文件**：业务文件元数据、上传下载、本地存储 / MinIO 适配
- **站内消息 / 公告**：消费通用 topic 落库，在线用户走 WebSocket 推送
- **跨服务**：消费 auth 的账号集成事件；通过 RestClient 调 auth 内部 API；反向暴露授权查询给 auth 拼 JWT claims

## 模块划分（Spring Modulith 9 模块）

包根 `com.eagle.system`，启动类 `EagleSystemApplication`。详细端口与协作约定见 [服务模块地图](../docs/service-modules.md)。

| 模块 | 包路径 | 职责 | allowedDependencies |
|---|---|---|---|
| **userrole** | `com.eagle.system.userrole` | 用户档案、角色定义、授权快照、认证账号查询 ACL | `base::dead-letter`、`log::query`、`tenant::query`、`tenant::command`、`tenant::port` |
| **tenant** | `com.eagle.system.tenant` | 多租户主数据、成员资格、角色权威归属（`TenantMember`）与租户邀请 | `{}`（完全隔离，对外暴露 `query`/`command`/`event`/`port`） |
| **log** | `com.eagle.system.log` | 系统操作日志、登录日志、统计趋势与审计记录 | `base::dead-letter` |
| **operations** | `com.eagle.system.operations` | 运营看板、服务状态探测 ACL、在线会话监控与强退 ACL | `log::query`、`userrole::query` |
| **message** | `com.eagle.system.message` | 通用站内消息中心（消费 `user_message_send`）与公告管理 | `tenant::query` |
| **realtime** | `com.eagle.system.realtime` | STOMP 长连接、聊天入口与 Redis 集群广播 | `message::event`、`message::announcement-event` |
| **file** | `com.eagle.system.file` | 文件元数据管理、本地 / MinIO 对象存储上传下载与软删除 | `userrole::query`、`tenant::query` |
| **dictionary** | `com.eagle.system.dictionary` | 数据字典与字典项管理 | `{}`（完全隔离） |
| **base** | `com.eagle.system.base` | 服务级安全配置与共享死信持久化存储（`dead-letter`） | `{}`（完全隔离） |

模块边界由各模块 `package-info.java` 的 `@ApplicationModule` 声明，CI 通过 `ModulithArchitectureTest` + `LayeredArchitectureTest` 无豁免静态校验。

`message` 通过 `@NamedInterface("event")` / `"announcement-event"` 发布领域事件，`realtime` 订阅并执行 WebSocket 推送。其他服务往 `user_message_send` 发布集成事件即可发送站内信。

### 站内信业务键

同租户内，非空 `bizKey` 代表一次投递。缺省时使用 `event:<eventId>`，显式传入同一串键仍视为同一来源。首次提交后固定接收人、解析后的消息分类、标题和正文。分类按现有约定忽略首尾空白与大小写，未知分类归入 `SYSTEM`。标题、正文逐字匹配，已读状态不影响重投。更改文案、纠正收件人或改分类须使用新业务键。批量发送要拆成逐收件人的独立事件，每条使用独立稳定的来源 ID 和业务键，例如 `order-shipped:<orderId>:<recipientId>`，总长不超过 128 字符。禁止在键中放入姓名、电话或正文。

同键并发使用 PostgreSQL 事务锁串行核对，保留租户级唯一索引。合法重投不再发布创建事件。冲突只写 `user_message_failure`，值班人员按[运维手册](../../deploy/operations/README.md)从授权视图按租户、来源 ID 和 failure_id 区分 `INTENT_CONFLICT` 与 `DELIVERY_FAILED`。冲突禁止直接重投。台账写失败时沿原消费链重试。处置时核对上游事件和原收件人，确认是否需要独立补发，禁止改写旧记录。先应用 System 迁移 `V202612220001`，既有失败和老版本死信写入沿用 `DELIVERY_FAILED`。

## 依赖

```
eagle-data-jpa-starter
eagle-redis-starter
eagle-resource-server-starter
eagle-amqp-starter
eagle-resilience-starter
eagle-openapi-starter
eagle-audit-log-starter
eagle-tracing-starter
eagle-restclient-starter          # lb://auth 内部 API

spring-boot-starter-webmvc
spring-boot-starter-websocket
io.minio:minio
springdoc-openapi-starter-webmvc-ui
spring-cloud-starter-consul-discovery
spring-cloud-starter-consul-config
```

PostgreSQL 驱动由 `eagle-data-jpa-starter` 提供。Flyway 执行 `db/migration` 中的脚本，Hibernate 校验映射。

## 启动

```bash
# 中间件：PostgreSQL / Redis / Consul / RabbitMQ
# compose 见 ../docker-compose.yml

export CONSUL_TOKEN=<service-token>
./gradlew :eagle-services:eagle-system-service:bootRun --args='--spring.profiles.active=local'
```

| 端点 | 默认地址（compose） | 说明 |
|---|---|---|
| Swagger UI | http://localhost:8082/swagger-ui.html | 经网关则为 `/v3/api-docs/system` |
| OpenAPI JSON | http://localhost:8082/v3/api-docs | 契约导出 |
| WebSocket（STOMP） | `ws://localhost:8082/ws-stomp` | 网关对外是 `/system/ws-stomp` |
| Actuator | http://localhost:8082/actuator/health | 健康检查 |
| 内部授权查询 | `/internal/authorization/{accountId}` | 仅集群内，网关会 403 |

## 与 auth-service 的集成

```
auth-service                         system-service
     │                                      │
     │  AMQP  account.registered / deleted  │
     │ ───────────────────────────────────▶ │  创建 / 删除 User（消费端幂等，禁止点对点 HTTP 兜底）
     │                                      │
     │  HTTP  GET /internal/authorization/{id}
     │ ───────────────────────────────────▶ │  JWT claims（姓名 + 角色码）
     │                                      │
     │  HTTP  /internal/accounts/**         │
     │  HTTP  /internal/online-users/**     │
     │  HTTP  /internal/account-blacklist/**
     │ ◀─────────────────────────────────── │  管理端账号 / 在线用户 / 黑名单
```

消费方在本模块独立声明 `AccountRegisteredMessage` 等，不 import auth 的 `*IntegrationEvent`。集成事件与同步内部接口契约分别维护在仓库 `docs/contracts/` 与 `docs/contracts/internal/`。

## 关键配置

| 配置项 | 说明 |
|---|---|
| `spring.datasource.*` | PostgreSQL，库名固定 `eagle_system` |
| `spring.security.oauth2.resourceserver.jwt.jwk-set-uri` | 直连 auth 的 JWKS，避免 issuer discovery 启动风暴 |
| `eagle.resource-server.permit-paths` | 额外公开路径；默认已放行 health / swagger |
| `eagle.websocket.endpoint` | 默认 `/ws-stomp` |
| `eagle.amqp.consumer-group` | 默认 `system_consumer`；`local` 会加 `_local` 后缀，避免和 dev 抢队列 |
| `eagle.storage.type` | 开发默认 `local`，独立生产服务强制使用 `minio`，见[多机部署手册](../docs/production-compose.md) |
| `spring.cloud.consul.*` | 注册名 `system`；KV：`config/system,<profile>/data` |

完整字段见 `src/main/resources/application.yml` 与 `application-{profile}.yml`。凭据进 Consul KV，不要写回 compose / yml。

## Profile

| Profile | 行为 |
|---|---|
| `local` | Consul KV 开、discovery 关。可用 `LOCAL_*` 指向本机中间件 |
| `dev` | 注册到 Consul，连容器网络内的 postgres / redis / rabbitmq |
| `prod` | `ddl-auto=validate`，Swagger 关闭，管理端口独立隔离（`MANAGEMENT_PORT:18082`），启用 ECS JSON 日志 |

`local` 连接共享开发库时，可设置 `SPRING_FLYWAY_ENABLED=false`，仅校验已应用的表结构。

## 测试

```bash
./gradlew :eagle-services:eagle-system-service:test
./gradlew :eagle-services:eagle-system-service:test --tests "*ModulithArchitectureTest"
./gradlew :eagle-services:eagle-system-service:test --tests "*LayeredArchitectureTest"
./gradlew :eagle-services:eagle-system-service:test --tests "*InternalApiContractTest"
```

## 容器化

```bash
./gradlew :eagle-services:eagle-system-service:stageBootJar
docker build -f eagle-services/Dockerfile \
  --build-arg JAR_FILE=eagle-system-service/build/docker/application.jar \
  --build-arg SERVER_PORT=8082 \
  -t eagle/system-service:2.0.0 eagle-services
```

compose 只注入引导参数（`CONSUL_*` / `SERVER_PORT` / `DB_NAME=eagle_system` / `JAVA_OPTS`）。其余见 [`../docs/consul-config.md`](../docs/consul-config.md)。

## 与其他服务的关系

```
浏览器 ─→ eagle-gateway-service ─→ eagle-system-service
                │                         │
                │                         ├─ Consul 注册发现
                │                         ├─ PostgreSQL（eagle_system）
                │                         ├─ Redis（缓存 / 会话辅助）
                │                         ├─ RabbitMQ（消费 auth 事件 / 站内信）
                │                         └─ RestClient → lb://auth
                └─ 不转发 /internal/**
```

## 角色创建与在线用户查询

在已授权的租户范围内，向 `POST /roles` 提交 `{"roleName":"编辑","roleCode":"editor","sortOrder":1}`。首次创建返回 201，同租户同编码并发或重试返回 HTTP 409，响应字段 `errorCode` 为 `20007`，文案按语言返回。不同租户可以复用角色编码。

`GET /monitor/online-users?page=0&size=50` 保留 `totalCount` 与 `users`，页码从零开始，单页最多 100 人。按最晚过期时间倒序、同分按身份键倒序分页，登录变化时各页不构成固定快照。普通管理员只查询当前租户，平台超级管理员看到全局列表。看板始终统计选中租户，查询中断时不缓存部分结果。升级先部署支持分页的新 Auth，再切换 System。
