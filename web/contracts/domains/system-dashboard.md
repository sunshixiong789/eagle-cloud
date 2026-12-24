# SYSTEM · 仪表盘

> 自动生成自 `contracts/openapi/system.openapi.json`，详细 TypeScript 类型见 `packages/contracts/src/generated/system.d.ts`（由 `@eagle/api-sdk` 统一重导出）。

| OperationId | Method & Gateway Path | Summary | Auth | Flags | Request → Response | Errors |
| --- | --- | --- | --- | --- | --- | --- |
| `getLogSummary` | `GET /system/dashboard/log-summary` | 获取今日日志类型分布 | authenticated | risk:read | — → LogSummaryResponse[] | — |
| `getLoginTrend` | `GET /system/dashboard/login-trend` | 获取登录趋势（近N天） | authenticated | risk:read | query(days) → LoginTrendResponse[] | — |
| `getStats` | `GET /system/dashboard/stats` | 获取统计卡片数据 | authenticated | risk:read | — → DashboardStatsResponse | — |
