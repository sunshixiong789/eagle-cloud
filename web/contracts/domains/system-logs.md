# SYSTEM · 系统日志

> 自动生成自 `contracts/openapi/system.openapi.json`，详细 TypeScript 类型见 `packages/contracts/src/generated/system.d.ts`（由 `@eagle/api-sdk` 统一重导出）。

| OperationId | Method & Gateway Path | Summary | Auth | Flags | Request → Response | Errors |
| --- | --- | --- | --- | --- | --- | --- |
| `queryLogsLogs` | `GET /system/logs` | 查询日志列表 | role:admin | risk:read, paged(0-based) | query(page, size, sort) → PageLogResponse | — |
| `exportLogs` | `GET /system/logs/export` | 导出日志（xlsx/csv，最多10000条） | role:admin | risk:read | query(request, format) → 200 void | — |
| `queryLogsLogsQuery` | `GET /system/logs/query` | 条件查询日志 | role:admin | risk:read, paged(0-based) | query(request, page, size, sort) → PageLogResponse | — |
| `getLogById` | `GET /system/logs/{id}` | 查询日志详情 | role:admin | risk:read | — → LogResponse | — |
