# SYSTEM · 租户管理

> 自动生成自 `contracts/openapi/system.openapi.json`，详细 TypeScript 类型见 `packages/contracts/src/generated/system.d.ts`（由 `@eagle/api-sdk` 统一重导出）。

| OperationId | Method & Gateway Path | Summary | Auth | Flags | Request → Response | Errors |
| --- | --- | --- | --- | --- | --- | --- |
| `listTenants` | `GET /system/api/tenants` | 查询租户列表 | platformAdmin | risk:read, paged(0-based) | query(page, size, sort) → PageTenantResponse | — |
| `createTenant` | `POST /system/api/tenants` | 创建租户 | platformAdmin | risk:write | CreateTenantRequest → TenantResponse | `TENANT_ALREADY_EXISTS(41002)`, `TENANT_DOMAIN_EXISTS(41003)` |
| `pageApiTenantsPage` | `GET /system/api/tenants/page` | 分页查询租户（稳定分页） | platformAdmin | risk:read, paged(0-based) | query(page, size, sort) → StablePageTenantResponse | — |
| `getTenant` | `GET /system/api/tenants/{tenantId}` | 查询租户详情 | platformAdmin | risk:read | — → TenantResponse | `TENANT_NOT_FOUND(41001)` |
| `updateTenant` | `PUT /system/api/tenants/{tenantId}` | 更新租户信息 | platformAdmin | risk:write | UpdateTenantRequest → TenantResponse | `TENANT_NOT_FOUND(41001)`, `TENANT_DOMAIN_EXISTS(41003)` |
| `activateTenant` | `POST /system/api/tenants/{tenantId}/activate` | 启用租户 | platformAdmin | risk:write | — → 204 void | `TENANT_NOT_FOUND(41001)` |
| `lifecycle` | `GET /system/api/tenants/{tenantId}/lifecycle` | 查询租户生命周期状态 | platformAdmin | risk:read | — → Lifecycle | `TENANT_NOT_FOUND(41001)` |
| `transition` | `POST /system/api/tenants/{tenantId}/lifecycle/{action}` | 执行租户生命周期流转 | platformAdmin | risk:write | — → Lifecycle | `TENANT_NOT_FOUND(41001)`, `DEFAULT_TENANT_PROTECTED(41006)`, `TENANT_CLOSURE_DENIED(41014)` |
| `export` | `GET /system/api/tenants/{tenantId}/members/export` | 分页导出租户成员 | platformAdmin | risk:read, paged(0-based) | query(page, size, sort) → StablePageTenantMemberResponse | `TENANT_NOT_FOUND(41001)` |
| `renew` | `POST /system/api/tenants/{tenantId}/renew` | 续期租户有效期 | platformAdmin | risk:write | Renewal → Lifecycle | `TENANT_NOT_FOUND(41001)` |
| `suspendTenant` | `POST /system/api/tenants/{tenantId}/suspend` | 停用租户 | platformAdmin | risk:write | — → 204 void | `TENANT_NOT_FOUND(41001)`, `DEFAULT_TENANT_PROTECTED(41006)` |
