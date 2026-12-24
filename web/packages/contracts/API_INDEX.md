# Eagle Cloud API 契约导航索引（AI 编程低 Token 入口）

> 由 `scripts/generate-api-sdk.mjs` 自动生成，请勿手工编辑。
> 同步命令：`pnpm gen:api`（本地快照）或 `pnpm gen:api --from-backend`（从 `../docs/contracts/openapi` 同步）。

- **契约覆盖**：2 个服务域，共 **104** 个对外 REST 端点，**147** 个结构化错误码。
- **推荐 AI 检索流程**：
  1. 先查下表定位业务域文档（`contracts/domains/<slug>.md`），获取精确路径、权限、分页、幂等与 Schema 名称；
  2. 需要字段级定义时，直接查看 `packages/api-sdk/src/generated/{auth,system}.d.ts` 中对应的 `components["schemas"][...]`；
  3. 错误码常量统一从 `@eagle/api-sdk` 引入 `EAGLE_ERROR_CODE` / `findEagleErrorMeta`，禁止硬编码魔法数字；
  4. 严禁手写后端 DTO `interface`；所有 API 封装应从 `generated/*.d.ts` 派生类型或通过 `systemContractClient` / `authContractClient` 调用。

## 业务域索引

| Service | Domain Tag | Endpoints | Auth Summary | Detail |
| --- | --- | ---: | --- | --- |
| `auth` | 短信服务 | 2 | authenticated | [auth-sms.md](./domains/auth-sms.md) |
| `auth` | 黑名单管理 | 3 | platformAdmin | [auth-blacklist.md](./domains/auth-blacklist.md) |
| `auth` | 账号管理 | 9 | platformAdmin; authenticated; platformAdmin \| self | [auth-accounts.md](./domains/auth-accounts.md) |
| `auth` | OAuth客户端管理 | 7 | platformAdmin | [auth-oauth-clients.md](./domains/auth-oauth-clients.md) |
| `system` | 公告（用户） | 3 | authenticated | [system-user-announcements.md](./domains/system-user-announcements.md) |
| `system` | 公告管理（后台） | 3 | authenticated | [system-announcements.md](./domains/system-announcements.md) |
| `system` | 角色管理 | 11 | authenticated; role:admin; platformAdmin | [system-roles.md](./domains/system-roles.md) |
| `system` | 审计日志 | 2 | authenticated | [system-audit-logs.md](./domains/system-audit-logs.md) |
| `system` | 文件管理 | 6 | authenticated | [system-files.md](./domains/system-files.md) |
| `system` | 我的租户 | 1 | authenticated | [system-my-tenants.md](./domains/system-my-tenants.md) |
| `system` | 系统监控 | 4 | role:admin; platformAdmin | [system-monitor.md](./domains/system-monitor.md) |
| `system` | 系统日志 | 4 | role:admin | [system-logs.md](./domains/system-logs.md) |
| `system` | 仪表盘 | 3 | authenticated | [system-dashboard.md](./domains/system-dashboard.md) |
| `system` | 用户管理 | 8 | role:admin; authenticated; platformAdmin | [system-users.md](./domains/system-users.md) |
| `system` | 站内消息 | 4 | authenticated | [system-messages.md](./domains/system-messages.md) |
| `system` | 字典管理 | 16 | authenticated; platformAdmin | [system-dicts.md](./domains/system-dicts.md) |
| `system` | 租户成员管理 | 4 | authenticated | [system-tenant-members.md](./domains/system-tenant-members.md) |
| `system` | 租户管理 | 11 | authenticated | [system-tenants.md](./domains/system-tenants.md) |
| `system` | tenant-invitation-controller | 3 | role:admin; authenticated | [system-tenant-invitations.md](./domains/system-tenant-invitations.md) |
