# SYSTEM · 租户管理

> 自动生成自 `contracts/openapi/system.openapi.json`，详细 TypeScript 类型见 `packages/api-sdk/src/generated/system.d.ts`。

| OperationId | Method & Gateway Path | Summary | Auth | Flags | Request → Response | Errors |
| --- | --- | --- | --- | --- | --- | --- |
| `listTenants` | `GET /system/api/tenants` | 查询租户列表 | authenticated | risk:read, paged(0-based) | query(page, size, sort) → PageTenantResponse | — |
| `createTenant` | `POST /system/api/tenants` | 创建租户 | authenticated | risk:write | CreateTenantRequest → TenantResponse | — |
| `pageApiTenantsPage` | `GET /system/api/tenants/page` | — | authenticated | risk:read, paged(0-based) | query(page, size, sort) → StablePageTenantResponse | — |
| `getTenant` | `GET /system/api/tenants/{tenantId}` | 查询租户详情 | authenticated | risk:read | — → TenantResponse | — |
| `updateTenant` | `PUT /system/api/tenants/{tenantId}` | 更新租户信息 | authenticated | risk:write | UpdateTenantRequest → TenantResponse | — |
| `activateTenant` | `POST /system/api/tenants/{tenantId}/activate` | 启用租户 | authenticated | risk:write | — → 204 void | — |
| `lifecycle` | `GET /system/api/tenants/{tenantId}/lifecycle` | — | authenticated | risk:read | — → Lifecycle | — |
| `transition` | `POST /system/api/tenants/{tenantId}/lifecycle/{action}` | — | authenticated | risk:write | — → Lifecycle | — |
| `export` | `GET /system/api/tenants/{tenantId}/members/export` | — | authenticated | risk:read, paged(0-based) | query(page, size, sort) → StablePageTenantMemberResponse | — |
| `renew` | `POST /system/api/tenants/{tenantId}/renew` | — | authenticated | risk:write | Renewal → Lifecycle | — |
| `suspendTenant` | `POST /system/api/tenants/{tenantId}/suspend` | 停用租户 | authenticated | risk:write | — → 204 void | — |
