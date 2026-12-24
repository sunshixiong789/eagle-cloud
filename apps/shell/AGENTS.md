# apps/shell 主基座约束

- **禁止静态依赖兄弟应用**：严禁 `import` 或在 `package.json` 中依赖 `apps/ops-remote` 或其他 `apps/*`；远程微应用一律走 `moduleRegistry.registerRemote()`。
- **生产零 Mock 红线**：所有 MSW 装载与 Dev Mock UI 必须包裹在 `import.meta.env.DEV` 内，生产默认 `enableMock=false`、`enableAi=false`。
- **安全与首屏预算**：`index.html` 严禁内联 `<script>`（破坏无 `unsafe-inline` CSP）；同步首屏 JS 受 `tests/bundle-split.test.ts` 严格体积门禁约束，重型布局/AI 面板/业务页面必须保持 `lazy()` 按需加载。
- **认证闭环**：退出登录在真实模式下必须走 OIDC `/connect/logout` 清理后端 SSO 会话，并遵守跨标签页 `BroadcastChannel('eagle.auth.sync')` 与 `query-cache-isolation` 隔离机制。
