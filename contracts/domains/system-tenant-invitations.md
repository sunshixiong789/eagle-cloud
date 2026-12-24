# SYSTEM · tenant-invitation-controller

> 自动生成自 `contracts/openapi/system.openapi.json`，详细 TypeScript 类型见 `packages/api-sdk/src/generated/system.d.ts`。

| OperationId | Method & Gateway Path | Summary | Auth | Flags | Request → Response | Errors |
| --- | --- | --- | --- | --- | --- | --- |
| `issue` | `POST /system/api/tenant/invitations` | — | role:admin | risk:write | Issue → Issued | — |
| `accept` | `POST /system/api/tenant/invitations/accept` | — | authenticated | risk:write | Accept → TenantMemberResponse | — |
| `revokeApiTenantInvitationsById` | `DELETE /system/api/tenant/invitations/{id}` | — | role:admin | risk:destructive | — → 204 void | — |
