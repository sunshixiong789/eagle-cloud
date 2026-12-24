# SYSTEM · 租户成员管理

> 自动生成自 `contracts/openapi/system.openapi.json`，详细 TypeScript 类型见 `packages/contracts/src/generated/system.d.ts`（由 `@eagle/api-sdk` 统一重导出）。

| OperationId | Method & Gateway Path | Summary | Auth | Flags | Request → Response | Errors |
| --- | --- | --- | --- | --- | --- | --- |
| `listMembers` | `GET /system/api/tenant/members` | 查询当前租户成员列表 | role:admin | risk:read, paged(0-based) | query(page, size, sort) → PageTenantMemberResponse | `TENANT_CONTEXT_MISSING(17003)` |
| `addMember` | `POST /system/api/tenant/members` | 添加租户成员 | role:admin | risk:write | AddTenantMemberRequest → TenantMemberResponse | `TENANT_CONTEXT_MISSING(17003)`, `TENANT_NOT_FOUND(41001)`, `TENANT_MEMBER_ALREADY_EXISTS(41008)`, `TENANT_MEMBER_LIMIT_EXCEEDED(41011)`, `TENANT_ROLE_SCOPE_MISMATCH(41013)` |
| `removeMember` | `DELETE /system/api/tenant/members/{accountId}` | 移除租户成员 | role:admin | risk:destructive | — → 204 void | `TENANT_CONTEXT_MISSING(17003)`, `TENANT_MEMBER_NOT_FOUND(41007)`, `TENANT_LAST_OWNER_PROTECTED(41010)` |
| `updateMemberRoles` | `PUT /system/api/tenant/members/{accountId}/roles` | 更新租户成员角色 | role:admin | risk:write | UpdateTenantMemberRolesRequest → TenantMemberResponse | `TENANT_CONTEXT_MISSING(17003)`, `TENANT_MEMBER_NOT_FOUND(41007)`, `TENANT_LAST_OWNER_PROTECTED(41010)`, `TENANT_MEMBER_LIMIT_EXCEEDED(41011)`, `TENANT_ROLE_SCOPE_MISMATCH(41013)` |
