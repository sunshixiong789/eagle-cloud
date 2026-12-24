# AUTH · 账号管理

> 自动生成自 `contracts/openapi/auth.openapi.json`，详细 TypeScript 类型见 `packages/contracts/src/generated/auth.d.ts`（由 `@eagle/api-sdk` 统一重导出）。

| OperationId | Method & Gateway Path | Summary | Auth | Flags | Request → Response | Errors |
| --- | --- | --- | --- | --- | --- | --- |
| `createAccount` | `POST /accounts` | 管理员创建账号 | platformAdmin | risk:write | CreateAccountRequest → Record<string, integer> | `ACCOUNT_ALREADY_EXISTS(11023)`, `PHONE_ALREADY_BOUND(11031)` |
| `resetPassword` | `POST /accounts/password/reset` | 短信验证码重置密码 | public | risk:write | ResetPasswordRequest → 204 void | `PHONE_NOT_BOUND(11030)`, `SMS_CODE_INVALID(11032)`, `ACCOUNT_FROZEN(11038)` |
| `register` | `POST /accounts/register` | 用户自主注册 | public | risk:write | RegisterAccountRequest → Record<string, integer> | `ACCOUNT_ALREADY_EXISTS(11023)`, `PHONE_ALREADY_BOUND(11031)`, `INVALID_PHONE_FORMAT(12005)` |
| `deleteAccount` | `DELETE /accounts/{accountId}` | 删除账号 | platformAdmin \| self | risk:destructive | — → 204 void | `ACCOUNT_NOT_FOUND(11022)`, `ADMIN_ACCOUNT_PROTECTED(11045)` |
| `freezeAccount` | `PATCH /accounts/{accountId}/freeze` | 冻结账号 | platformAdmin | risk:write | FreezeAccountRequest → 204 void | `ACCOUNT_NOT_FOUND(11022)`, `ACCOUNT_FREEZE_UNTIL_INVALID(11040)`, `ADMIN_ACCOUNT_PROTECTED(11045)` |
| `changePassword` | `PUT /accounts/{accountId}/password` | 修改密码 | self | risk:write | ChangePasswordRequest → 204 void | `ACCOUNT_NOT_FOUND(11022)` |
| `bindPhone` | `POST /accounts/{accountId}/phone` | 绑定手机号 | self | risk:write | BindPhoneRequest → Record<string, boolean> | `ACCOUNT_NOT_FOUND(11022)`, `PHONE_ALREADY_BOUND(11031)`, `SMS_CODE_INVALID(11032)`, `ACCOUNT_PHONE_ALREADY_SET(11033)`, `ACCOUNT_FROZEN(11038)` |
| `changePhone` | `PUT /accounts/{accountId}/phone` | 修改手机号 | self | risk:write | ChangePhoneRequest → 204 void | `ACCOUNT_NOT_FOUND(11022)`, `PHONE_ALREADY_BOUND(11031)`, `SMS_CODE_INVALID(11032)`, `PHONE_NOT_CHANGED(11050)` |
| `unfreezeAccount` | `PATCH /accounts/{accountId}/unfreeze` | 解冻账号 | platformAdmin | risk:write | — → 204 void | `ACCOUNT_NOT_FOUND(11022)`, `ACCOUNT_NOT_FROZEN(11039)` |
