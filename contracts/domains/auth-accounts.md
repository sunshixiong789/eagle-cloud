# AUTH · 账号管理

> 自动生成自 `contracts/openapi/auth.openapi.json`，详细 TypeScript 类型见 `packages/api-sdk/src/generated/auth.d.ts`。

| OperationId | Method & Gateway Path | Summary | Auth | Flags | Request → Response | Errors |
| --- | --- | --- | --- | --- | --- | --- |
| `createAccount` | `POST /accounts` | 管理员创建账号 | platformAdmin | risk:write | CreateAccountRequest → Record<string, integer> | — |
| `resetPassword` | `POST /accounts/password/reset` | 短信验证码重置密码 | authenticated | risk:write | ResetPasswordRequest → 204 void | — |
| `register` | `POST /accounts/register` | 用户自主注册 | authenticated | risk:write | RegisterAccountRequest → Record<string, integer> | — |
| `deleteAccount` | `DELETE /accounts/{accountId}` | 删除账号 | platformAdmin \| self | risk:destructive | — → 204 void | — |
| `freezeAccount` | `PATCH /accounts/{accountId}/freeze` | 冻结账号 | platformAdmin | risk:write | FreezeAccountRequest → 204 void | — |
| `changePassword` | `PUT /accounts/{accountId}/password` | 修改密码 | self | risk:write | ChangePasswordRequest → 204 void | — |
| `bindPhone` | `POST /accounts/{accountId}/phone` | 绑定手机号 | self | risk:write | BindPhoneRequest → Record<string, boolean> | — |
| `changePhone` | `PUT /accounts/{accountId}/phone` | 修改手机号 | self | risk:write | ChangePhoneRequest → 204 void | — |
| `unfreezeAccount` | `PATCH /accounts/{accountId}/unfreeze` | 解冻账号 | platformAdmin | risk:write | — → 204 void | — |
