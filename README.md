# Eagle Cloud Web · 前端微服务与 AI 原生开发底座

面向 [`eagle-cloud`](../easy-mind/eagle-cloud) 后端（Spring Boot 4 / Spring Modulith / Spring Authorization Server / Gateway WebMVC）构建的企业级中台前端底座，采用 **先 Monorepo 模块化单体、后按需平滑拆分为 Module Federation 2.0 远程微前端** 的演进式架构，并内置 **AI 原生底座（`@eagle/ai`）** 与 **极简静态部署方案**。

架构评估与两期演进路线详见 [docs/architecture/foundation-roadmap.md](docs/architecture/foundation-roadmap.md)。

## 核心技术栈

- **框架与语言**：React 19 + TypeScript 5.9 (Strict)
- **构建与微前端**：Rsbuild 2 / Rslib (Rspack) + Module Federation 2.0 (`@module-federation/rsbuild-plugin` + Runtime)
- **UI、样式与可视化**：Ant Design v6（原生 CSS 变量 + `<StyleProvider layer>`）+ Tailwind CSS v4 + AntV（`@antv/g2` v5 `<EagleChart>` + `@antv/gpt-vis` AI 流式图表）
- **AI 原生底座**：`@eagle/ai`（Vercel AI SDK v7 + 多租户物理隔离会话 + `AppModule` 上下文感知与 RBAC/人工确认受控工具 + 全局 Copilot 抽屉与 `Cmd/Ctrl+K`）
- **路由、状态与国际化**：React Router v7 + TanStack Query v5 + Zustand v5 + Zod v4 + `i18next`
- **实时、契约与观测**：`@stomp/stompjs`（`/system/ws-stomp` 租户隔离推送）+ `openapi-typescript` + `msw` + W3C `traceparent` / `fetchLater` Telemetry
- **交付与门禁**：pnpm Workspace + Turborepo + Changesets + Biome + Vitest + Playwright + 非 root Nginx Docker / Compose

## 快速启动

```bash
# 1. 安装依赖
pnpm install

# 2. 复制环境变量模板（默认开启 MSW Dev Mock，不启后端也可完整体验登录、图表、多租户与 AI 流式助手）
cp .env.example .env

# 3. 本地一体化启动（访问 http://localhost:3000）
pnpm dev

# 4. 启动 MF 2.0 远程微前端模式（同时启动基座 :3000 与远程模块 ops_remote :3001）
pnpm dev:mf
```

## 与 `eagle-cloud` 后端联调

1. 启动后端网关（默认 `http://localhost:8080`）或 `eagle-monolith-service`。
2. 在 `.env` 中设置：

   ```env
   PUBLIC_GATEWAY_URL=http://localhost:8080
   PUBLIC_ENABLE_MOCK=false
   ```

3. 访问 `http://localhost:3000/login`，选择 **OAuth2 PKCE 登录**（`client_id=eagleWeb`）或 **短信验证码登录**（`grant_type=sms_code`）。
4. 确保 `eagle-auth-service` 中 `eagleWeb` 客户端的 `redirect_uris` 包含 `http://localhost:3000/auth/callback`。

## 脚手架与业务项目派生

```bash
# 新增本地 Monorepo 业务模块（阶段一推荐）
pnpm scaffold:module --name=order --title="订单中心"

# 新增独立可部署的 MF 2.0 远程业务模块（阶段二拆分）
pnpm scaffold:module --name=billing --title="计费中心" --mode=remote --port=3002

# 派生新的下游业务仓库（支持私服 npm 消费或 workspace 全量模式）
pnpm export:template --name=easy-mind-web --title="Easy Mind 中台" --target=../easy-mind-web --consume=registry
```

## 极简静态部署

详见 [deploy/README.md](deploy/README.md)：

```bash
# Docker Compose 一键启动非 root Nginx 静态容器（运行期自动生成 /env-config.js）
docker compose -f deploy/docker-compose.yml up --build -d

# 预览 CDN / MinIO / OSS 静态发布缓存策略
pnpm publish:static:dry
```

## 质量门禁、发包与冒烟测试

```bash
pnpm check            # 一键执行 lint + typecheck + test(含架构边界与 MSW 契约测试) + build
pnpm build:packages   # 使用 rslib 构建 5 个 @eagle/* 私服可发布底座包（ESM + .d.ts）
pnpm test:e2e         # 运行 Playwright 端到端冒烟测试
pnpm gen:api          # 从运行中的网关 /v3/api-docs/{auth,system} 生成 TS 契约（追加 --check 检测漂移）
```
