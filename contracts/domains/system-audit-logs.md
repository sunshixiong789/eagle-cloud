# SYSTEM · 审计日志

> 自动生成自 `contracts/openapi/system.openapi.json`，详细 TypeScript 类型见 `packages/api-sdk/src/generated/system.d.ts`。

| OperationId | Method & Gateway Path | Summary | Auth | Flags | Request → Response | Errors |
| --- | --- | --- | --- | --- | --- | --- |
| `query` | `GET /system/audit-logs` | 分页查询审计日志 | authenticated | risk:read, paged(0-based) | query(request, page, size, sort) → PageAuditLogResponse | — |
| `getById` | `GET /system/audit-logs/{id}` | 查询审计日志详情 | authenticated | risk:read | — → AuditLogResponse | — |
