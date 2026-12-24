# SYSTEM · 租户成员管理

> 自动生成自 `contracts/openapi/system.openapi.json`，详细 TypeScript 类型见 `packages/contracts/src/generated/system.d.ts`（由 `@eagle/api-sdk` 统一重导出）。

| OperationId | Method & Gateway Path | Summary | Auth | Flags | Request → Response | Errors |
| --- | --- | --- | --- | --- | --- | --- |
| `listMembers` | `GET /system/api/tenant/members` | 查询当前租户成员列表 | role:admin | risk:read, paged(0-based) | query(page, size, sort) → PageTenantMemberResponse | — |
| `addMember` | `POST /system/api/tenant/members` | 添加租户成员 | role:admin | risk:write | AddTenantMemberRequest → TenantMemberResponse | — |
| `removeMember` | `DELETE /system/api/tenant/members/{accountId}` | 移除租户成员 | role:admin | risk:destructive | — → 204 void | — |
| `updateMemberRoles` | `PUT /system/api/tenant/members/{accountId}/roles` | 更新租户成员角色 | role:admin | risk:write | UpdateTenantMemberRolesRequest → TenantMemberResponse | — |
