# SYSTEM · 公告管理（后台）

> 自动生成自 `contracts/openapi/system.openapi.json`，详细 TypeScript 类型见 `packages/contracts/src/generated/system.d.ts`（由 `@eagle/api-sdk` 统一重导出）。

| OperationId | Method & Gateway Path | Summary | Auth | Flags | Request → Response | Errors |
| --- | --- | --- | --- | --- | --- | --- |
| `listAdminAnnouncements` | `GET /system/admin/announcements` | 公告分页列表（含已撤回/已过期，后台审计用） | role:admin | risk:read, paged(0-based) | query(pageable) → PageAnnouncementAdminView | — |
| `publish` | `POST /system/admin/announcements` | 发布公告（持久化 + 失效缓存 + 触发跨实例 WebSocket 广播） | role:admin | risk:write | PublishAnnouncementRequest → Record<string, integer> | `ROLE_REQUIRED(30554)`, `TAG_UNAVAILABLE(30555)` |
| `revokeAdminAnnouncementsById` | `DELETE /system/admin/announcements/{id}` | 撤回公告（逻辑删除 + 失效缓存） | role:admin | risk:destructive | — → 200 void | `ANNOUNCEMENT_NOT_FOUND(30551)` |
