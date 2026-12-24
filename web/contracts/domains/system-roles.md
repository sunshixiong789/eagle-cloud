# SYSTEM · 角色管理

> 自动生成自 `contracts/openapi/system.openapi.json`，详细 TypeScript 类型见 `packages/contracts/src/generated/system.d.ts`（由 `@eagle/api-sdk` 统一重导出）。

| OperationId | Method & Gateway Path | Summary | Auth | Flags | Request → Response | Errors |
| --- | --- | --- | --- | --- | --- | --- |
| `listRoles` | `GET /system/roles` | 查询角色列表 | authenticated | risk:read, paged(0-based) | query(page, size, sort) → PageRoleResponse | — |
| `createRole` | `POST /system/roles` | 创建角色 | role:admin | risk:write | CreateRoleRequest → RoleResponse | `ROLE_CODE_EXISTS(20007)` |
| `pageRolesPage` | `GET /system/roles/page` | 分页查询角色（稳定分页） | authenticated | risk:read, paged(0-based) | query(page, size, sort) → StablePageRoleResponse | — |
| `queryRoles` | `GET /system/roles/query` | 条件查询角色 | role:admin | risk:read, paged(0-based) | query(request, page, size, sort) → PageRoleResponse | — |
| `getRoleById` | `GET /system/roles/{id}` | 查询角色详情 | authenticated | risk:read | — → RoleResponse | `ROLE_NOT_FOUND(20002)` |
| `updateRole` | `PUT /system/roles/{id}` | 更新角色 | role:admin | risk:write | UpdateRoleRequest → RoleResponse | `ROLE_NOT_FOUND(20002)`, `ROLE_SYSTEM_PROTECTED(20003)` |
| `deleteRole` | `DELETE /system/roles/{id}` | 删除角色 | role:admin | risk:destructive | — → 204 void | `ROLE_NOT_FOUND(20002)`, `ROLE_SYSTEM_PROTECTED(20003)`, `ROLE_IN_USE(20020)` |
| `configureScope` | `PUT /system/roles/{id}/data-scope` | 配置角色数据权限范围 | platformAdmin | risk:write | ScopeRequest → 200 void | `ROLE_NOT_FOUND(20002)` |
| `disableRole` | `PATCH /system/roles/{id}/disable` | 禁用角色 | role:admin | risk:write | — → 204 void | `ROLE_NOT_FOUND(20002)`, `ROLE_SYSTEM_PROTECTED(20003)` |
| `enableRole` | `PATCH /system/roles/{id}/enable` | 启用角色 | role:admin | risk:write | — → 204 void | `ROLE_NOT_FOUND(20002)` |
| `getUsersByRole` | `GET /system/roles/{id}/users` | 查询拥有该角色的用户列表 | role:admin | risk:read, paged(0-based) | query(page, size, sort) → PageUserResponse | — |
