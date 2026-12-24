# SYSTEM · 站内消息

> 自动生成自 `contracts/openapi/system.openapi.json`，详细 TypeScript 类型见 `packages/contracts/src/generated/system.d.ts`（由 `@eagle/api-sdk` 统一重导出）。

| OperationId | Method & Gateway Path | Summary | Auth | Flags | Request → Response | Errors |
| --- | --- | --- | --- | --- | --- | --- |
| `listMessages` | `GET /system/messages` | 消息列表（分页，按时间倒序） | authenticated | risk:read, paged(0-based) | query(pageable) → PageUserMessageResponse | — |
| `markAllReadMessagesReadAll` | `PATCH /system/messages/read-all` | 全部标记已读 | authenticated | risk:write | — → Record<string, integer> | — |
| `unreadCountMessagesUnreadCount` | `GET /system/messages/unread-count` | 未读数 | authenticated | risk:read | — → Record<string, integer> | — |
| `markRead` | `PATCH /system/messages/{id}/read` | 标记单条已读 | authenticated | risk:write | — → 200 void | `MESSAGE_NOT_FOUND(30501)` |
