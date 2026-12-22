# eagle-auth-service

Eagle 平台**认证服务**：OAuth2 授权服务器、账号聚合根、第三方登录、短信验证码、Token 黑名单与在线态。

已从 `eagle-system-service` 拆出，Consul 注册名 **`auth`**，默认监听 `:9090`。

## 定位

- **OAuth2 Authorization Server**（Spring Authorization Server）
- **账号生命周期**：注册、改密、换绑手机、冻结、注销
- **登录方式**：授权码 + PKCE、刷新令牌、微信小程序 / App / PC / H5、短信验证码、Apple
- **内部 API**：在线用户、账号快照、黑名单，供 system 管理端调用
- **集成事件**：账号注册 / 删除 / 换绑手机，经 RabbitMQ 发给 system 等消费方

## 模块划分

包根 `com.eagle.auth`，启动类 `EagleAuthApplication`。唯一业务模块：

| 模块 | 包路径 | allowedDependencies |
|---|---|---|
| **core** | `com.eagle.auth.core` | `{}`（完全隔离） |

分层：`interfaces → application → domain ← infrastructure`，配置契约放在与四层平级的 `core/config`。

## 依赖

```
eagle-data-jpa-starter
eagle-redis-starter
eagle-resource-server-starter
eagle-resilience-starter
eagle-amqp-starter
eagle-outbox-starter
eagle-openapi-starter
eagle-audit-log-starter
eagle-encrypt-starter
eagle-tracing-starter
eagle-restclient-starter          # 调 system /internal/authorization/{id}

spring-boot-starter-webmvc
spring-boot-starter-thymeleaf
spring-boot-starter-oauth2-authorization-server
spring-cloud-starter-consul-discovery
spring-cloud-starter-consul-config
```

微信通过 RestClient 调用官方接口。

## 启动

```bash
./gradlew :eagle-services:eagle-auth-service:bootRun --args='--spring.profiles.active=local'
```

本机默认连接本地 PostgreSQL、Redis 和 RabbitMQ。通过环境变量提供数据库和签名密钥等凭据。启用 Consul KV 时设置 `CONSUL_CONFIG_ENABLED=true`，并按部署的 ACL 配置提供 `CONSUL_TOKEN`。

| 端点 | 默认地址 | 说明 |
|---|---|---|
| Swagger UI | http://localhost:9090/swagger-ui.html | 经网关聚合为 `/v3/api-docs/auth` |
| Token | http://localhost:9090/oauth2/token | 网关按原路径透传 |
| Authorize | http://localhost:9090/oauth2/authorize | 授权码 |
| JWK Set | http://localhost:9090/oauth2/jwks | 资源服务器拉公钥 |
| OIDC Discovery | `/.well-known/openid-configuration` | issuer 由 `eagle.oauth.issuer` 指定 |
| 登录页 | http://localhost:9090/login | Thymeleaf |
| 短信 / 账号自助 | `/sms/**` `/accounts/**` | 网关透传 |
| 内部 API | `/internal/online-users/**` `/internal/account-blacklist/**` | 仅集群内 |

业务表和 OAuth2 表从 `db/migration` 迁移到 PostgreSQL。Flyway 先应用迁移，Hibernate 随后校验 JPA 映射。

已下线的 `taobao_app`、`phone_one_click` 和 `social_bind` 由迁移从客户端授权列表清理。清理后没有其他授权类型的客户端会被禁用。历史账号、已有身份绑定及授权记录保留。若部署环境覆盖了客户端授权列表，需同步更新覆盖值。

## 默认客户端

| 客户端 | Client ID | 授权类型 | 认证方式 |
|---|---|---|---|
| Web | `eagleWeb` | `authorization_code`、`refresh_token`、`wechat_mini_program`、`sms_code` | 无（公开客户端，必须 PKCE） |
| App | `eagleApp` | `refresh_token`、`sms_code`、`wechat_app`、`wechat_mini_program`、`apple_app` | 无 |

| 项 | 值 |
|---|---|
| Access Token | 1 小时 |
| Refresh Token | 30 天 |
| Scopes | `openid`、`profile`、`email`、`address`、`phone` |

机器客户端通过 `/oauth-clients` 登记，使用 `client_credentials`。资源服务通过 `SCOPE_<scope>` 鉴权。

## 登录 grant_type

| grant_type | 用途 | 关键参数 |
|---|---|---|
| `authorization_code` | 标准授权码 + PKCE | `code` / `code_verifier` |
| `refresh_token` | 刷新令牌 | `refresh_token` |
| `sms_code` | 短信验证码 | `phone` / `code` |
| `wechat_mini_program` | 微信小程序 | `js_code` |
| `wechat_app` | 微信 App | 微信授权码 |
| `apple_app` | Sign in with Apple | `identity_token` / `authorization_code` / `nonce` |

微信和 Apple 首次验证成功后创建独立账号，已绑定的第三方身份继续登录原账号。短信登录只查找已有手机号。绑定手机号时，已被其他账号使用的号码返回冲突。旧客户端可以继续读取绑定响应中的 `merged: false`。

短信验证码示例：

```http
POST /oauth2/token
Content-Type: application/x-www-form-urlencoded

grant_type=sms_code&phone=13800001234&code=123456&client_id=eagleWeb
```

## 与 system-service 的集成

`EAGLE_AUTHORIZATION_SYSTEM_ENABLED=true` 启用 System 授权查询。仓库的联合部署 Compose 默认启用，独立运行默认关闭。独立运行时，初始化管理员具有本地管理权限。已有环境首次切换为独立运行时，使用现有管理员密码完成身份确认。

```
本服务发布 AMQP 集成事件（消费方各自声明 Message 类）：
  account.registered / account.deleted / account.phone_changed
  事件契约：docs/contracts/*.json

同步内部接口（/internal/**）：
  调用 GET lb://system/internal/authorization/{accountId}   → JWT 姓名 + 角色码
  账号事件由 Outbox 投递，发布失败必须重抛，禁止点对点 HTTP 兜底
  暴露 /internal/online-users/**、/internal/account-blacklist/**、/internal/accounts/**
  内部 API 契约：docs/contracts/internal/（由 InternalApiContractTest 双向守护）
```

Token 撤销与在线态走 Redis：`token:blacklist:{jti}`、`account:online:{accountId}`。

## 关键配置

| 配置项 | 说明 |
|---|---|
| `eagle.oauth.issuer` | Token `iss`。`local` 默认 `http://localhost:9090`，经网关时应是网关对外 URL |
| `eagle.jwt.keystore-location` | `dev`/`local` 默认 `classpath:jwt-keystore.p12`；**`prod` 无默认值**，必须通过 `EAGLE_JWT_KEYSTORE_LOCATION` 挂载外部 `file:` 密钥库（且运行时拒绝 `ClassPathResource`） |
| `eagle.jwt.keystore-password` | 环境 / KV：`EAGLE_JWT_KEYSTORE_PASSWORD`，无默认值 |
| `eagle.admin.password` | `EAGLE_ADMIN_PASSWORD`，无默认值，缺则 fail-fast |
| `eagle.remember-me.key` | `EAGLE_REMEMBER_ME_KEY`，集群必须一致 |
| `eagle.amqp.consumer-group` | 默认 `auth_consumer`；`local` 加 `_local` 后缀 |
| `spring.cloud.consul.*` | KV：`config/auth,<profile>/data` |
| `APPLE_CLIENT_ID` | 启用 Apple 登录时必填 |
| `SMS_WEBHOOK_URL` | 通用短信网关地址，认证服务以 HTTP POST 发送 `{"phone":"...","code":"..."}` |
| `SMS_WEBHOOK_TOKEN` | 可选 Bearer Token |

短信网关返回 HTTP 2xx 表示接受请求。未配置网关时，短信发送返回错误。

## 多实例运行

- Auth 通过 Spring Session Redis 共享浏览器会话，默认命名空间为 `eagle:auth:sessions`。所有实例使用相同的 Redis 库、`EAGLE_SESSION_NAMESPACE`、Remember Me 密钥、issuer 和 JWT 密钥集。
- 短信按手机号共享 60 秒发送窗口，验证码 5 分钟内仅能成功使用一次。Redis 故障时发送和校验失败，不回退到本机。
- 按 JTI 强制下线需先确认撤销写入。Redis 操作失败时返回错误，恢复后可重试。该操作只针对目标访问令牌。首次切换与回退见[部署手册](../docs/production-compose.md)。

## Profile

| Profile | 行为 |
|---|---|
| `local` | 默认关闭 Consul KV 和发现，连接本地中间件，使用本机 issuer |
| `dev` | 注册到 Consul，连容器网络 |
| `prod` | `ddl-auto=validate`，Swagger 关闭，管理端口独立隔离（`MANAGEMENT_PORT:19090`），启用 ECS JSON 日志与外部 JWT 密钥库校验 |

## 测试

```bash
./gradlew :eagle-services:eagle-auth-service:test
./gradlew :eagle-services:eagle-auth-service:test --tests "*ModulithArchitectureTest"
./gradlew :eagle-services:eagle-auth-service:test --tests "*LayeredArchitectureTest"
./gradlew :eagle-services:eagle-auth-service:test --tests "*IntegrationEventContractTest"
./gradlew :eagle-services:eagle-auth-service:test --tests "*InternalApiContractTest"
```

## Outbox 与手机号事件运维

账号事件通过 `eagle-outbox-starter`（Namastack `outbox_record`）外发，`eagle_auth_events::#{'account-' + #this.accountId()}` 保证同一账号的创建、手机号变更与删除顺序投递。历史 `event_publication` 表及监听器继续支持旧载荷重放，并由 `LocalPublicationRetention` 按统一保留期清理。

`EAGLE_AUTH_EVENTS_PHONE_CHANGED_EXTERNALIZATION_ENABLED` 在 Auth 和单体的默认值均为 `false`。仅在需兼容既有订阅方时显式设为 `true`，核对路由与消费契约后重启相关实例。该开关只控制手机号变更事件的外发。

1. 在 Auth 库查询 `handler_id = 'auth.account.phone-changed'` 且 `status = 'FAILED'` 的记录，核对 `id`、`record_key` 与处置工单。
2. 对确认退役的记录执行 `SELECT eagle_archive_retired_phone_change(?, ?)`，绑定原记录 ID 与处置原因。返回 `1` 表示记录已原子移入 `eagle_outbox_retired_record`，返回 `0` 表示没有符合条件的记录（归档含原始载荷，沿用 Outbox 访问权限）。
3. 核对同排序键的后续删除记录达到 `COMPLETED`，并确认 System 的用户副本已删除。仍有订阅方的环境保持外发，修复 RabbitMQ 路由后按原记录 ID 重试。

## 容器化

```bash
./gradlew :eagle-services:eagle-auth-service:stageBootJar
docker build -f eagle-services/Dockerfile \
  --build-arg JAR_FILE=eagle-auth-service/build/docker/application.jar \
  --build-arg SERVER_PORT=9090 \
  -t eagle/auth-service:2.0.0 eagle-services
```

compose 库名固定 `DB_NAME=eagle_auth`。引导参数与 ACL 见 [`../docs/consul-config.md`](../docs/consul-config.md)。

## 管理员创建用户档案

`POST /accounts` 的 `name` 与 `nickname` 分别限 64 字符。姓名仅由 System 管理，Auth 仅在建档事件和必要的重试记录内携带。无姓名时保留 `eagle_auth_events` 上原有 `account.registered` 契约。带姓名时只发往 `eagle_system_profiles` 同名路由，避免通配订阅者收到姓名。单体经同一契约进程内投递。既有档案和注销墓碑优先，重复和晚到事件不更新资料。旧账号需通过档案更新入口更正。

先升级 System 消费者并确认受限交换机、绑定、死信与回放权限，再升级 Auth。只授权 Auth 发布、System 用户域消费，运维侧只读脱敏状态，限制原文、死信与备份访问并按资料保留策略清理。回退前先暂停带姓名建号并排空相关 Outbox 与队列，避免旧发布器忽略新字段。

## 在线会话索引

多租户模式下，`/system/users` 和 `/system/users/query` 只显示当前选定租户内的在线状态，平台管理员查看该租户成员时也遵循此规则。平台在线监控仍按全局去重。关闭多租户后保留原全局批查。新[内部接口](../../docs/contracts/internal/README.md)要求 `sessions.read` 和明确的租户，租户批查失败时成员页返回错误，禁止使用全局状态补齐。三服务先升级所有 Auth，再升级 System。旧 System 仍会查全局，须在恢复成员列表流量前排空旧实例。

登录、切换签发的会话沿用各自令牌有效期。新令牌不会自动撤销其他仍有效的令牌。单 Redis 主库上，原件和按平台、租户隔离的有序集由脚本一并更新。人数以账号去重，旧载荷无账号时按用户名，展示最近登录的有效会话。过期时间取同一身份的最大有效期，强退或注销后重算。单个账号在同一范围超过 100 个有效会话时分页明确失败，计数仍按一个身份统计。此实现需要 Redis 允许脚本和多键操作，未验证 Redis Cluster 跨槽。

账号反查以 `online:deadline:u:{accountId}` 的毫秒截止时间为准，每批取至多 100 个有效成员，并核对原件和撤销事实。兼容集合 `account:online:{accountId}` 继续双写。未完成迁移或缺少期限索引时，按游标分批核对旧集合。每次滚动登录、恢复和反查最多清除 64 个到期成员，写入另抽查一批旧成员。Redis 需支持 `PEXPIRETIME`，使用持久化且禁止主动淘汰会话键。

### 强退与补偿

强退脚本按剩余寿命写入撤销标记、登记清理任务并摘除在线原件和索引。数据库删除按 JTI 幂等执行，有外层事务时等提交后再确认。超时或返回不可用时保持撤销，不能恢复旧令牌。旧版只写了标记的会话由后台抽查和当前页的有限次修复摘除。

- 每秒按 Redis 时间领取至多 32 个到期任务，每次领取保留 5 秒，失败最多自动尝试 8 次。超过上限进入 `online:revoke:exhausted`，正常处理其他任务。关注 `eagle_online_revocation_pending`、`eagle_online_revocation_exhausted` 和 `EagleOnlineCleanupStalled`。
- 排除 Redis 或授权库故障后，由授权运维在受控环境内按耗尽集合逐条调用已有强退操作。核对授权行已删除、旧令牌仍拒绝、任务已自动确认、其他会话未受影响。禁止手动删除黑名单、待处理集合或直接把任务标为成功。工单和日志不得保存令牌、会话标识或原件。

### 回退再升级签收

1. 在维护窗口冻结新签发、刷新与切换，排空并确认所有旧 Auth 或单体写入端已退出。保留一条旧版合成登录作见证。核对没有 `online:v2:building` 持有者，再单独移除 `online:v2:ready`。不可在共享环境开展破坏性演练。
2. 启动新版。每 30 秒检查重建条件，使用 120 秒可续期独占租约，每 100 条原件主动停顿 50 毫秒。发布前在线统计明确不可用，旧代自然过期，看板缓存最多保留 300 秒。失败先排查原件和 Redis，等租约结束再试。禁止强删租约。
3. 验证 `online:v2:epoch`、`online:v2:ready`、`online:v3:verified` 一致。抽查见证原件的 `PEXPIRETIME` 等于账号反查、全局及租户明细的截止时间。核对去重人数、在线页和真实访问，撤销见证令牌后应立即收到 401，同账号另一会话继续成功。全部通过再恢复流量。
4. 后台每两秒以共享游标抽查原件。发现不一致或读到索引基数异常时撤销就绪并重建。检查 `EagleOnlineIndexInconsistent`、`eagle_online_index_inconsistencies`（近 5 分钟发现过异常）和 `eagle_online_repair_failures_total`。抽样有延迟，不能代替旧写入端退出及回填核对。
