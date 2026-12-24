# SYSTEM · 用户管理

> 自动生成自 `contracts/openapi/system.openapi.json`，详细 TypeScript 类型见 `packages/contracts/src/generated/system.d.ts`（由 `@eagle/api-sdk` 统一重导出）。

| OperationId | Method & Gateway Path | Summary | Auth | Flags | Request → Response | Errors |
| --- | --- | --- | --- | --- | --- | --- |
| `queryUsersUsers` | `GET /system/users` | 查询用户列表 | role:admin | risk:read, paged(0-based) | query(page, size, sort) → PageUserResponse | — |
| `getCurrentUser` | `GET /system/users/me` | 查询当前用户详情 | authenticated | risk:read | — → UserResponse | `USER_NOT_FOUND(10001)` |
| `updateCurrentUser` | `PUT /system/users/me` | 更新当前用户档案 | authenticated | risk:write | UpdateProfileRequest → UserResponse | `USER_NOT_FOUND(10001)` |
| `queryUsersUsersQuery` | `GET /system/users/query` | 条件查询用户 | role:admin | risk:read, paged(0-based) | query(request, page, size, sort) → PageUserResponse | — |
| `getUserById` | `GET /system/users/{id}` | 查询用户详情 | role:admin | risk:read | — → UserResponse | `USER_NOT_FOUND(10001)` |
| `updateUser` | `PUT /system/users/{id}` | 更新用户档案 | platformAdmin | risk:write | UpdateUserRequest → UserResponse | `USER_NOT_FOUND(10001)` |
| `getUserRoles` | `GET /system/users/{id}/roles` | 获取用户已分配角色 | role:admin | risk:read | — → AssignedRoleResponse[] | `USER_NOT_FOUND(10001)` |
| `assignRoles` | `PATCH /system/users/{id}/roles` | 分配角色 | role:admin | risk:write | AssignRolesRequest → 204 void | `USER_NOT_FOUND(10001)`, `MAX_ROLES_EXCEEDED(10013)`, `ADMIN_USER_PROTECTED(10014)`, `TENANT_CONTEXT_MISSING(17003)`, `TENANT_ROLE_SCOPE_MISMATCH(41013)` |
