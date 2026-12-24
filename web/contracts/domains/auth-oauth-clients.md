# AUTH · OAuth客户端管理

> 自动生成自 `contracts/openapi/auth.openapi.json`，详细 TypeScript 类型见 `packages/contracts/src/generated/auth.d.ts`（由 `@eagle/api-sdk` 统一重导出）。

| OperationId | Method & Gateway Path | Summary | Auth | Flags | Request → Response | Errors |
| --- | --- | --- | --- | --- | --- | --- |
| `queryClients` | `GET /auth/oauth-clients` | 查询OAuth客户端列表 | platformAdmin | risk:read, paged(0-based) | query(page, size, sort) → PageOAuthClientResponse | — |
| `createClient` | `POST /auth/oauth-clients` | 创建OAuth客户端 | platformAdmin | risk:write | CreateOAuthClientRequest → OAuthClientResponse | `CLIENT_ID_EXISTS(11017)` |
| `getClientById` | `GET /auth/oauth-clients/{id}` | 查询OAuth客户端详情 | platformAdmin | risk:read | — → OAuthClientResponse | `CLIENT_NOT_FOUND(11016)` |
| `updateClient` | `PUT /auth/oauth-clients/{id}` | 更新OAuth客户端 | platformAdmin | risk:write | UpdateOAuthClientRequest → OAuthClientResponse | `CLIENT_NOT_FOUND(11016)` |
| `deleteClient` | `DELETE /auth/oauth-clients/{id}` | 删除OAuth客户端 | platformAdmin | risk:destructive | — → 204 void | `CLIENT_NOT_FOUND(11016)` |
| `disableClient` | `PATCH /auth/oauth-clients/{id}/disable` | 禁用OAuth客户端 | platformAdmin | risk:write | — → 204 void | `CLIENT_NOT_FOUND(11016)` |
| `enableClient` | `PATCH /auth/oauth-clients/{id}/enable` | 启用OAuth客户端 | platformAdmin | risk:write | — → 204 void | `CLIENT_NOT_FOUND(11016)` |
