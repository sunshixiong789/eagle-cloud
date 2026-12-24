# SYSTEM · 系统监控

> 自动生成自 `contracts/openapi/system.openapi.json`，详细 TypeScript 类型见 `packages/contracts/src/generated/system.d.ts`（由 `@eagle/api-sdk` 统一重导出）。

| OperationId | Method & Gateway Path | Summary | Auth | Flags | Request → Response | Errors |
| --- | --- | --- | --- | --- | --- | --- |
| `queryLoginLogs` | `GET /system/monitor/login-logs` | 查询登录日志 | role:admin | risk:read, paged(0-based) | query(request, page, size, sort) → LoginLogStatsResponse | — |
| `listOnlineUsers` | `GET /system/monitor/online-users` | 获取在线用户列表 | role:admin | risk:read | query(page, size) → OnlineUserListResponse | — |
| `forceLogout` | `DELETE /system/monitor/online-users/{tokenId}` | 强制下线指定用户 | role:admin | risk:destructive | — → 204 void | — |
| `listServices` | `GET /system/monitor/services` | 获取注册中心服务列表 | platformAdmin | risk:read | — → ServiceStatusResponse[] | — |
