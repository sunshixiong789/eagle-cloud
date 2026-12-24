# SYSTEM · 公告（用户）

> 自动生成自 `contracts/openapi/system.openapi.json`，详细 TypeScript 类型见 `packages/contracts/src/generated/system.d.ts`（由 `@eagle/api-sdk` 统一重导出）。

| OperationId | Method & Gateway Path | Summary | Auth | Flags | Request → Response | Errors |
| --- | --- | --- | --- | --- | --- | --- |
| `listAnnouncements` | `GET /system/announcements` | 公告列表（按 publish_time 降序，含已读标记） | authenticated | risk:read | — → AnnouncementView[] | — |
| `markAllReadAnnouncementsReadAll` | `POST /system/announcements/read-all` | 标记当前用户应见公告全部已读（推进游标到最新一条） | authenticated | risk:write | — → 200 void | — |
| `unreadCountAnnouncementsUnreadCount` | `GET /system/announcements/unread-count` | 未读公告数 | authenticated | risk:read | — → Record<string, integer> | — |
