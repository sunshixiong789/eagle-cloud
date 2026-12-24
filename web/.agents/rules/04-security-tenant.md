# 04 · 安全、认证与多租户红线

- **OAuth2 登录**：支持标准 Authorization Code + PKCE 与 `grant_type=sms_code`；严禁在 URL 查询参数或 `localStorage` 中传递或持久化 AccessToken / RefreshToken。
- **多租户切换**：切换租户必须通过 `/oauth2/token` 的 `grant_type=tenant_switch` 重新签发 JWT；**严禁**普通用户主动设置 `X-Tenant-Id` 请求头（后端会直接拒绝并返回 403 `17002`）。仅 `ROLE_super_admin` 显式跨租户排障时允许由 `httpClient` 注入。
- **跨标签页同步**：登录、切租户、登出由 `BroadcastChannel('eagle.auth.sync')` 自动同步，同时通过 `eagleEventBus` 广播 `tenant:switched` 与 `auth:logged-out`，下游缓存与 AI 会话必须响应清理。
- **实时消息隔离**：STOMP 订阅必须通过 CONNECT 帧传递 `Authorization: Bearer <JWT>`，公告主题按 `/topic/tenants/{tenantId}/announcements` 隔离。
- **静态部署安全头**：生产 Nginx 模板必须保留 `CSP`、`X-Content-Type-Options: nosniff`、`X-Frame-Options: DENY`、`Referrer-Policy`、`Permissions-Policy` 及 `COOP/CORP`，并禁止对 `index.html`、`env-config.js`、`mf-manifest.json` 启用强缓存。
