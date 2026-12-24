# AUTH · 黑名单管理

> 自动生成自 `contracts/openapi/auth.openapi.json`，详细 TypeScript 类型见 `packages/contracts/src/generated/auth.d.ts`（由 `@eagle/api-sdk` 统一重导出）。

| OperationId | Method & Gateway Path | Summary | Auth | Flags | Request → Response | Errors |
| --- | --- | --- | --- | --- | --- | --- |
| `query` | `GET /auth/admin/blacklist` | 查询黑名单（分页） | platformAdmin | risk:read, paged(0-based) | query(type, value, page, size, sort) → PageBlacklistResponse | — |
| `add` | `POST /auth/admin/blacklist` | 新增黑名单条目 | platformAdmin | risk:write | AddBlacklistRequest → BlacklistResponse | `ACCOUNT_FREEZE_UNTIL_INVALID(11040)`, `BLACKLIST_DUPLICATE(11043)`, `ADMIN_ACCOUNT_PROTECTED(11045)` |
| `remove` | `DELETE /auth/admin/blacklist/{id}` | 删除黑名单条目 | platformAdmin | risk:destructive | — → 204 void | `BLACKLIST_NOT_FOUND(11044)` |
