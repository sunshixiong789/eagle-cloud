# AUTH · 短信服务

> 自动生成自 `contracts/openapi/auth.openapi.json`，详细 TypeScript 类型见 `packages/contracts/src/generated/auth.d.ts`（由 `@eagle/api-sdk` 统一重导出）。

| OperationId | Method & Gateway Path | Summary | Auth | Flags | Request → Response | Errors |
| --- | --- | --- | --- | --- | --- | --- |
| `sendCode` | `POST /sms/code` | 发送短信验证码 | public | risk:write | query(phone) → 200 void | `SMS_RATE_LIMIT(11012)`, `SMS_SEND_FAILED(11013)`, `INVALID_PHONE_FORMAT(12005)` |
| `sendResetCode` | `POST /sms/code/reset` | 发送找回密码验证码 | public | risk:write | query(phone) → 200 void | `SMS_RATE_LIMIT(11012)`, `SMS_SEND_FAILED(11013)`, `PHONE_NOT_BOUND(11030)`, `INVALID_PHONE_FORMAT(12005)` |
