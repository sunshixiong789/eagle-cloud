# SYSTEM · 租户邀请

> 自动生成自 `contracts/openapi/system.openapi.json`，详细 TypeScript 类型见 `packages/contracts/src/generated/system.d.ts`（由 `@eagle/api-sdk` 统一重导出）。

| OperationId | Method & Gateway Path | Summary | Auth | Flags | Request → Response | Errors |
| --- | --- | --- | --- | --- | --- | --- |
| `issue` | `POST /system/api/tenant/invitations` | 签发租户邀请 | role:admin | risk:write | Issue → Issued | `TENANT_CONTEXT_MISSING(17003)`, `TENANT_NOT_FOUND(41001)`, `TENANT_ROLE_SCOPE_MISMATCH(41013)` |
| `accept` | `POST /system/api/tenant/invitations/accept` | 接受租户邀请 | authenticated | risk:write | Accept → TenantMemberResponse | `TENANT_NOT_FOUND(41001)`, `TENANT_MEMBER_ALREADY_EXISTS(41008)`, `TENANT_MEMBER_LIMIT_EXCEEDED(41011)`, `INVITATION_UNAVAILABLE(41015)` |
| `revokeApiTenantInvitationsById` | `DELETE /system/api/tenant/invitations/{id}` | 撤销租户邀请 | role:admin | risk:destructive | — → 204 void | `TENANT_CONTEXT_MISSING(17003)`, `INVITATION_UNAVAILABLE(41015)` |
