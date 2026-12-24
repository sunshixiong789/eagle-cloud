# Eagle Cloud Web · 前端微服务与 AI 原生开发底座

面向 [`eagle-cloud`](../README.md) 后端（Java 25 / Spring Boot 4 / Spring Modulith / Spring Authorization Server / Gateway WebMVC）构建的企业级中台前端底座，采用 **「先 Monorepo 模块化单体，后按需平滑拆分为 Module Federation 2.0 远程微前端」** 的演进式架构，并内置 **离线 OpenAPI 3.1 契约治理**、**AI 原生底座（`@eagle/ai`）** 与 **极简静态部署方案**。

---

## 文档导航（按角色快速直达）

| 你想做什么                                                                                    | 推荐阅读                                                               |
| --------------------------------------------------------------------------------------------- | ---------------------------------------------------------------------- |
| **新手第一次上手**：5 分钟跑起来、理解目录结构与核心概念                                      | [新手快速入门指南](docs/getting-started.md)                            |
| **开发多模块 & 拆分微前端**：新建本地模块、跨模块通信、将本地模块平滑拆为 MF 2.0 远程应用     | [多模块开发与 MF 2.0 拆分实战指南](docs/multi-module-and-splitting.md) |
| **其他后端服务接入 / 建新子系统**：新微服务如何接入中台、派生独立项目、消费私服 `@eagle/*` 包 | [基于底座开发其他子系统指南](docs/building-subsystems.md)              |
| **前后端契约与 AI 编程**：离线 OpenAPI 同步、强类型客户端、Zod 契约锁、错误码与低 Token 索引  | [前后端契约治理与 AI 编程指南](docs/api-contracts-and-ai.md)           |
| **UI 规范与组件契约**：颜色语义 Token、CRUD 标准骨架、AntD v6 + Tailwind v4 规则              | [全站视觉与组件契约 (DESIGN.md)](DESIGN.md)                            |
| **容器与静态发布**：非 root Nginx、运行期 `env-config.js` 注入、CDN/OSS 缓存策略              | [极简静态部署指南](deploy/README.md)                                   |
| **架构演进背景**：底座两期设计与工程治理总览                                                  | [架构演进路线图](docs/architecture/foundation-roadmap.md)              |
| **AI 编码工具入口**：规则总纲、硬约束与低 Token API 导航                                      | [AGENTS.md](AGENTS.md) · [API 契约索引](contracts/API_INDEX.md)        |

---

## 仓库地图（30 秒看懂分层）

依赖方向严格单向：`apps/* -> modules/* -> packages/{ui, ai, api-sdk, contracts} -> packages/core`（由 `tests/architecture-boundary.test.ts` 自动门禁守护）：

```text
web/
├── apps/                        # 可独立构建与部署的应用（应用间禁止互引）
│   ├── shell/                   # 中台主基座（认证、布局、路由装配、MF 2.0 远程宿主）
│   └── ops-remote/              # 示例 MF 2.0 远程微应用（可独立运行/独立部署/热挂载）
├── modules/                     # 阶段一纯源码态本地业务微模块（模块间禁止互引）
│   └── system/                  # 系统管理域（用户、角色、租户、字典、日志、文件、公告等）
├── packages/                    # 可通过 rslib 构建发私服 npm 的 6 大底座包 + 私有 Mock
│   ├── core/                    # @eagle/core：AppModule 协议、OAuth2 PKCE、零包装 HTTP、RBAC、STOMP、i18n、EventBus
│   ├── ui/                      # @eagle/ui：AntD v6 + Tailwind v4、PageContainer、EagleTable、EagleChart、Zod 契约锁
│   ├── ai/                      # @eagle/ai：Vercel AI SDK v7、多租户隔离会话、受控工具与人工确认、@antv/gpt-vis
│   ├── api-sdk/                 # @eagle/api-sdk：平台公共域纯净 SDK、强类型 OpenAPI 客户端、EAGLE_ERROR_CODE
│   ├── contracts/               # @eagle/contracts：零运行时静态契约包（OpenAPI 3.1 JSON + .d.ts + 错误码 + 索引）
│   ├── config/                  # @eagle/config：共享 tsconfig、网关代理与 MF 2.0 单例共享预设
│   └── mocks/                   # @eagle/mocks (private)：MSW 网络层 Mock，Dev / Vitest / Playwright 三端复用
├── contracts/                   # 离线 OpenAPI 3.1 快照与低 Token AI 导航索引（API_INDEX.md + domains/*.md）
├── deploy/                      # 非 root Nginx Dockerfile、Compose、env-config.js 注入与 CDN 发布脚本
├── scripts/                     # 脚手架（scaffold:module）、项目派生（export:template）、契约生成（gen:api）
└── docs/                        # 开发者文档体系
```

---

## 核心技术栈

- **框架与语言**：React 19 + TypeScript 5.9 (Strict)
- **构建与微前端**：Rsbuild 2 / Rslib (Rspack) + Module Federation 2.0 (`@module-federation/rsbuild-plugin` + Runtime)
- **UI、样式与可视化**：Ant Design v6（原生 CSS 变量 + `<StyleProvider layer>`）+ Tailwind CSS v4 + AntV（`@antv/g2` v5 `<EagleChart>` + `@antv/gpt-vis` AI 流式图表）
- **AI 原生底座**：`@eagle/ai`（Vercel AI SDK v7 + 多租户物理隔离会话 + `AppModule` 上下文感知与 RBAC/人工确认受控工具 + 全局 Copilot 抽屉与 `Cmd/Ctrl+K`）
- **路由、状态与国际化**：React Router v8 + TanStack Query v5 + Zustand v5 + Zod v4 + `i18next`
- **契约、实时与观测**：离线 OpenAPI 3.1 快照 + `openapi-typescript` + `msw` + `@stomp/stompjs`（`/system/ws-stomp`）+ W3C `traceparent` / `fetchLater` Telemetry
- **交付与门禁**：pnpm Workspace (`catalog:`) + Turborepo + Changesets + Biome + Vitest + Playwright + 非 root Nginx Docker / Compose

---

## 5 分钟快速启动

以下命令都在前端工程目录执行。在全栈仓库中先进入 `web/`；独立导出的项目在其根目录执行。

```bash
# 1. 安装依赖（Node >= 22.22, pnpm 12+）
pnpm install

# 2. 复制环境变量模板（默认开启 MSW Dev Mock，不启动后端也能完整体验登录、多租户、图表与 AI 助手）
cp .env.example .env

# 3. 本地一体化启动（访问 http://localhost:3000）
pnpm dev

# 4. 体验 MF 2.0 远程微前端热插拔（同时启动基座 :3000 与远程模块 ops_remote :3001）
pnpm dev:mf
```

> 本地开发态访问 `http://localhost:3000/__dev/ui-gallery` 可直接预览所有 `@eagle/ui` 标准组件与浅/深色、紧凑密度效果。

---

## 常用开发与治理命令速查

```bash
# --- 契约与后端联调 ---
pnpm check:backend      # 一键诊断后端网关、OAuth2 OIDC 与 OpenAPI 连通性
pnpm gen:api            # 基于本地离线快照生成 TS 类型、错误码常量、API_INDEX.md 与 @eagle/contracts
pnpm gen:api --from-backend  # 从 ../docs/contracts/openapi 同步最新离线契约
pnpm gen:api --check    # CI 契约零漂移校验

# --- 模块脚手架与子系统派生 ---
pnpm scaffold:module --name=order --title="订单中心"                           # 阶段一：本地 Monorepo 模块
pnpm scaffold:module --name=billing --title="计费中心" --mode=remote --port=3002 # 阶段二：MF 2.0 远程微应用
pnpm export:template --name=nova-web --title="Nova 中台" --target=../../nova-web --consume=registry # 派生独立子系统仓库

# --- 质量门禁、测试与发包 ---
pnpm check              # 全量门禁：Biome 检查 + TypeScript 类型检查 + Vitest(含架构边界与 OpenAPI MSW 校验) + 全量构建
pnpm build:packages     # 使用 rslib 构建 6 个可发布底座包（ESM + .d.ts）
pnpm run lint:antd      # 扫描全仓 AntD v6 废弃 API 与最佳实践
pnpm test:arch          # 仅运行跨模块架构边界门禁测试
pnpm test:e2e           # 运行 Playwright 端到端冒烟测试
pnpm test:visual        # 运行浅/深色/紧凑密度/窄屏视觉回归对比

# --- 静态部署 ---
docker compose -f deploy/docker-compose.yml up --build -d  # 非 root Nginx + 运行期 env-config.js
pnpm publish:static:dry                                     # 预览 CDN/OSS 缓存策略发布计划
```
