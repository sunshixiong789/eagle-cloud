# AUTH · 短信服务

> 自动生成自 `contracts/openapi/auth.openapi.json`，详细 TypeScript 类型见 `packages/api-sdk/src/generated/auth.d.ts`。

| OperationId | Method & Gateway Path | Summary | Auth | Flags | Request → Response | Errors |
| --- | --- | --- | --- | --- | --- | --- |
| `sendCode` | `POST /sms/code` | 发送短信验证码 | authenticated | risk:write | query(phone) → 200 void | — |
| `sendResetCode` | `POST /sms/code/reset` | 发送找回密码验证码 | authenticated | risk:write | query(phone) → 200 void | — |
