# SYSTEM · 我的租户

> 自动生成自 `contracts/openapi/system.openapi.json`，详细 TypeScript 类型见 `packages/contracts/src/generated/system.d.ts`（由 `@eagle/api-sdk` 统一重导出）。

| OperationId | Method & Gateway Path | Summary | Auth | Flags | Request → Response | Errors |
| --- | --- | --- | --- | --- | --- | --- |
| `listMyTenants` | `GET /system/api/tenants/mine` | 查询我的租户列表 | authenticated | risk:read | — → TenantOptionView[] | — |
