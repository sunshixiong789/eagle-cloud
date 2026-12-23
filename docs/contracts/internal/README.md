# 内部 HTTP API（`/internal/**`）跨服务契约清单

本目录维护 `eagle-auth-service` 与 `eagle-system-service` 之间同步 HTTP 内部接口的**双边契约基准**（由 `InternalPathBlockingFilter` 在网关层统一拦截，仅集群内 OAuth2 `client_credentials` 调用方允许访问）。

两侧服务均通过各自测试中的 `InternalApiContractTest` 校验：

- 生产方（Provider）序列化字段与本目录契约样例逐一对齐；
- 消费方（Consumer）反序列化可完整读取必需字段，并容忍新增可选字段（`@JsonIgnoreProperties(ignoreUnknown = true)`）；
- Controller 的 `@RequestMapping` 与下游 `@HttpExchange` 路径前缀保持一致。

## 端点与契约台账

| 服务提供方 | 调用方 | HTTP | 路径 | 所需 OAuth2 Scope | 状态码语义 | 契约文件 |
|---|---|---|---|---|---|---|
| `eagle-auth-service` | `eagle-system-service` | `GET` | `/internal/accounts/{accountId}` | `SCOPE_accounts.read` | 200 返回快照；404 不存在 | [auth-account-snapshot.json](auth-account-snapshot.json) |
| `eagle-auth-service` | `eagle-system-service` | `GET` | `/internal/accounts/by-username/{username}` | `SCOPE_accounts.read` | 200 返回快照；404 不存在 | [auth-account-snapshot.json](auth-account-snapshot.json) |
| `eagle-auth-service` | `eagle-system-service` | `GET` | `/internal/accounts/count` | `SCOPE_accounts.read` | 200 返回 `long` 总数 | — |
| `eagle-auth-service` | `eagle-system-service` | `POST` | `/internal/accounts/batch` | `SCOPE_accounts.read` | 请求体为 ID 集合（≤100）；返回存在账号快照数组 | [auth-account-batch-request.json](auth-account-batch-request.json) / [auth-account-snapshot.json](auth-account-snapshot.json) |
| `eagle-auth-service` | `eagle-system-service` | `POST` | `/internal/accounts/by-phones` | `SCOPE_accounts.read` | 请求体为手机号集合（≤100）；返回存在账号快照数组 | [auth-account-snapshot.json](auth-account-snapshot.json) |
| `eagle-auth-service` | `eagle-system-service` | `GET` | `/internal/online-users` | `SCOPE_sessions.read` | 兼容数组，最多返回平台首批 100 个去重账号 | [auth-online-user.json](auth-online-user.json) |
| Auth | System | POST | `/internal/online-users/tenant-account-ids` | `SCOPE_sessions.read` | 必填查询参数 tenant，按当前成员页的可信租户选取在线账号。每次最多 100 个账号，失败禁止回落全局 | [请求](auth-account-batch-request.json) |
| Auth | System | POST | `/internal/online-users/online-account-ids` | `SCOPE_sessions.read` | 原全局批查，保留单租户兼容。多租户成员页禁用 | [请求](auth-account-batch-request.json) |
| Auth | System | GET | `/internal/online-users/page` | `SCOPE_sessions.read` | tenant 可省略表示平台，page 从 0 开始，size 为 1–100。索引未知或残缺返回 503 | [auth-online-page.json](auth-online-page.json) |
| Auth | System | GET | `/internal/online-users/count` | `SCOPE_sessions.read` | tenant 可省略表示平台。返回去重人数，读取中断返回 503 | long |
| Auth | System | GET | `/internal/online-users/belongs` | `SCOPE_sessions.read` | tenant 和 tokenId 必填。仅归属匹配返回 true | boolean |
| `eagle-auth-service` | `eagle-system-service` | `GET` | `/internal/online-users/by-account/{accountId}` | `SCOPE_sessions.read` | 200 返回 JTI 字符串列表 | — |
| `eagle-auth-service` | `eagle-system-service` | `DELETE` | `/internal/online-users/{tokenId}` | `SCOPE_sessions.revoke` | 必填 actorId、requestId，由 System 从当前操作人和请求上下文提取。先升级调用端，强退结果与审计按请求关联 | — |
| `eagle-auth-service` | `eagle-system-service` | `GET` | `/internal/account-blacklist/{accountId}` | `SCOPE_blacklist.read` | 200 返回黑名单记录；204 无记录 | [auth-account-blacklist.json](auth-account-blacklist.json) |
| `eagle-auth-service` | `eagle-system-service` | `POST` | `/internal/account-blacklist/batch` | `SCOPE_blacklist.read` | 只读，按 accountIds 批查，200 返回命中记录数组 | [请求](auth-account-blacklist-batch-request.json) / [响应](auth-account-blacklist-batch-response.json) |
| `eagle-system-service` | `eagle-auth-service` | `GET` | `/internal/authorization/{accountId}` | `SCOPE_authorization.read` | 只读。显式 tenantId 优先，无指定租户时 Auth 可传 preferredTenantId，失效成员按可用成员排序回退。404 表示不存在 | [无租户](system-authorization-view.json) / [有租户](system-authorization-tenant-view.json) |
| `eagle-system-service` | `eagle-auth-service` | `POST` | `/internal/users/from-account` | `SCOPE_users.sync` | 204 幂等同步创建（与 `AccountRegistered.json` 同构）。缺少 accountId 或用户名为空白返回 400 | [../AccountRegistered.json](../AccountRegistered.json) |
| `eagle-system-service` | `eagle-auth-service` | `DELETE` | `/internal/users/from-account/{accountId}` | `SCOPE_users.sync` | 204 幂等同步删除 | — |

两条 from-account 接口仅保留兼容。当前账号创建和删除经 Outbox 投递事件，禁止补发 HTTP 写请求。
执行 python3 -B deploy/verification/rules.py 校对台账、服务端路由、调用端声明、授权规则及机器客户端权限。

## 兼容性规则

1. **禁止原地删除或重命名已有字段**；需要演进结构时遵循先增字段（消费方忽略未知字段），确认全集群升级后再择期清理。
2. **破坏性路径/字段变更**须在提供方保留旧路径或双写兼容期，并同步更新本台账及双侧 `InternalApiContractTest`。
3. 所有 `/internal/**` 端点默认由 `eagle-openapi-starter`（`eagle.openapi.exclude-internal-paths=true`）从对外 OpenAPI 文档中剔除，避免向公网/Swagger UI 暴露内部契约。
