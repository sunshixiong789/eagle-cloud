# Eagle Cloud Web 前端项目规则

本文件是团队成员与 AI 编程工具共用的前端工程规则入口。默认使用**简体中文**沟通。

本规范作用于前端工程。下文路径和 pnpm 命令均以前端目录为基准。<!-- monorepo-only:start -->在全栈仓库根目录执行时请统一改用 `pnpm --dir web <cmd>` 或根 `Makefile` 目标（`make api`、`make test-web`、`make check`），先读上级 `AGENTS.md` 的跨端约定，再读目标目录的规则。<!-- monorepo-only:end -->独立模板可直接使用已提交快照。

- <!-- monorepo-only:start -->接口变更从仓库根目录执行 `make api` 和 `make api-check`。<!-- monorepo-only:end -->先查 `contracts/API_INDEX.md`，按需读域文档与生成类型，禁止手改快照或生成文件。
- 新增页面按 `.agents/rules/06-feature-dod-checklist.md` 验收。MSW 测试和真实网关联调分开报告，禁止把跳过的测试计为通过。

## 架构基线与仓库地图

- **架构模式**：pnpm Monorepo 模块化单体（先合后拆）+ 预置 **Module Federation 2.0** 远程拆分能力 + 混合复用模式（核心包支持 `rslib` 构建发私服 npm + 整仓模板导出器）。
- **核心技术栈**：React 19、TypeScript 5.9（Strict）、Rsbuild 2 / Rslib（Rspack）、`@module-federation/rsbuild-plugin` 2.x、Ant Design v6、Tailwind CSS v4、AntV（`@antv/g2` v5 + `@antv/gpt-vis`）、Vercel AI SDK v7（`ai` / `@ai-sdk/react`）、React Router v8、TanStack Query v5、Zustand v5、Zod v4、`i18next`、`msw`、STOMP (`@stomp/stompjs`)、Biome、Vitest、Playwright。
- **目录分层**：
  - `apps/*`：所有可独立构建/部署的应用（`apps/shell` 中台主基座、`apps/ops-remote` MF 2.0 独立远程微应用；应用间严禁互相依赖）。
  - `modules/*`：按业务域隔离的纯源码态本地微模块（如 `modules/system`，内部按 `src/features/<slice>/` 垂直切片组织）。
  - `packages/core`：纯底座核心（支持 `@eagle/core/{auth,http,module,realtime,telemetry}` 子路径导出与 `sideEffects: false`，覆盖 `AppModule`、运行期配置、OAuth2 PKCE、零包装 HTTP、RBAC、STOMP、`i18next`、EventBus、Telemetry）。
  - `packages/api-sdk`：对齐 `eagle-cloud` 后端平台公共域真实 DTO 与端点的纯净请求层（DTO 全部派生自离线 OpenAPI 3.1 契约，含 `systemContractClient` / `authContractClient` 强类型客户端、`EAGLE_ERROR_CODE` 错误码常量、`fileApi` 201/202 暂存轮询与流式下载，无内联 Mock；业务域私有 API 归属各自 `modules/<domain>/src/features/`）。
  - `packages/contracts`：零运行时依赖的可发布静态契约包（`@eagle/contracts`），打包 `auth`/`system` OpenAPI 3.1 JSON、`error-codes.json`、TypeScript 类型与 `API_INDEX.md`，供多仓/派生项目按版本消费。
  - `contracts/`：离线 OpenAPI 3.1 快照与低 Token AI 契约导航索引（`contracts/API_INDEX.md` + `contracts/domains/*.md`）。
  - `packages/ui`：全站共享设计系统（`Ant Design v6` + `Tailwind CSS v4` `@layer` 隔离、`EagleThemeProvider`、`AuthGuard`、`PageContainer`、`EagleTable`、`EagleChart`（支持 `@eagle/ui/chart` 子路径隔离 `@antv/g2` v5）、`EagleUpload`、Zod v4 表单校验桥接、`PageErrorBoundary`、`RemoteErrorBoundary`、`formatApiError`）。
  - `packages/ai`：AI 原生底座（Vercel AI SDK v7 `createEagleChatTransport`、多租户物理隔离会话、只读 `aiContext` 与受控 RBAC + 人工确认 `aiTools`、全局 `EagleCopilotDrawer` + `Cmd/Ctrl+K`、`@antv/gpt-vis` 流式容错图表渲染）。
  - `packages/config`：共享 TypeScript 配置、网关开发代理与 MF 2.0 单例共享依赖预设。
  - `packages/mocks`：私有 MSW 网络层 Mock 处理器（`private: true` 不发布 npm），供 `apps/shell`、`apps/*-remote` 独立预览与 `tests/` 契约测试三端复用。
  - `deploy/`：极简静态产物部署资产（非 root Nginx 多阶段 Docker 镜像、Docker Compose、启动期 `env-config.js` 注入与 CDN/OSS 静态发布脚本）。
  - `.agents/`：按需读取的前端规则库（`.agents/rules/00~06`）与模块开发 Skill（`.agents/skills/eagle-web-module`）。

## 前端硬约束（由 `tests/architecture-boundary.test.ts` 门禁守护）

1. **禁止兄弟业务模块与应用互相依赖**：`modules/A` 严禁通过包名或相对路径 `import` `modules/B`，`apps/A` 严禁依赖或导入 `apps/B`（如 `apps/shell` 禁止静态依赖 `apps/ops-remote`）；跨模块通信一律走 `@eagle/core` 的 `eagleEventBus` 或路由跳转。
2. **严格单向分层与依赖版本治理**：`apps/* -> modules/* -> packages/{ui,ai,api-sdk} -> packages/core`，严禁 `packages/*` 反向依赖 `modules/*` 或 `apps/*`，严禁 `@eagle/core` 依赖 `@eagle/ui`、`@eagle/ai` 或 `@eagle/api-sdk`；共享依赖统一走 `pnpm-workspace.yaml` 的 `catalog:`，禁止在 `package.json` 中使用 `"latest"`。
3. **严格对齐 `eagle-cloud` 后端契约**：
   - 后端无 `ApiResult` 包装，成功直接消费响应 JSON；分页接口一律使用 `toSpringPageQuery` / `EagleTable` 完成 Spring Data 0-based 与 AntD 1-based 自动换算。
   - 多租户切换必须走 `/oauth2/token` 的 `grant_type=tenant_switch` 重新签发 JWT；**严禁**普通用户主动设置 `X-Tenant-Id` 请求头（后端会返回 403 `17002`）。
   - **禁止**在 URL 查询参数或 `localStorage` 中传递或持久化 AccessToken / RefreshToken。
   - 严禁在 `packages/api-sdk` 中编写硬编码 Mock 分支，所有开发与测试 Mock 统一维护在 `packages/mocks`（`@eagle/mocks`）。
4. **样式、图表与 AI 规范**：
   - Ant Design v6 必须包裹在 `<StyleProvider layer>` 内，CSS 层序保持 `@layer theme, base, antd, components, utilities;`；主题支持三态（`system` / `light` / `dark`）。
   - 页面图表统一使用 `<EagleChart>`（`@antv/g2` v5 底层），禁止直接引入 `@ant-design/charts` / `@ant-design/plots`；AI 流式图表由 `@eagle/ai` 内置 `@antv/gpt-vis` 渲染。
   - 前端严禁存放模型 API Key；`@eagle/ai` 的写操作工具必须经过 RBAC 校验与人工确认卡片（Human-in-the-loop）。
5. **模块内部规范（轻量 DDD 边界 + FSD Lite 垂直切片）**：
   - 业务模块内部按 `src/features/<slice>/` 垂直切片组织（禁止跨切片直接互引，复用到 ≥2 个切片时提取至本模块 `src/shared/`）；不引入完整 7 层 FSD（`widgets/entities/processes`）与后端式重型 DDD（`Entity Class / Repository`）。
   - 仅在复杂前端计算/状态机场景下按需抽离纯 TS `domain.ts`（严禁引入 `react` / `antd` / `@eagle/ui`）并配 Vitest 单测。
6. **新增业务模块与派生项目优先使用脚手架**：
   - 新增模块：`pnpm scaffold:module --name=<kebab-name> --title="<中文名>" [--mode=remote --port=3002]`
   - 派生业务仓库：`pnpm export:template --name=<project-name> --title="<中文名>" --target=../../<dir> [--consume=registry|workspace]`

## 按需读取规则（`.agents/rules/`）

| 场景                                           | 规则路径                                    |
| ---------------------------------------------- | ------------------------------------------- |
| 编码风格、TS Strict、单测基线                  | `.agents/rules/00-core.md`                  |
| Monorepo 分层、MF 2.0 单例共享与运行期配置     | `.agents/rules/01-architecture-mf.md`       |
| 后端零包装契约、分页、文件 201/202 与 MSW      | `.agents/rules/02-api-contract.md`          |
| AntD v6 + Tailwind v4、AntV G2 图表与 Zod 表单 | `.agents/rules/03-ui-tailwind-antd.md`      |
| 全站视觉契约、语义 Token 与页面骨架规范        | `DESIGN.md`                                 |
| OAuth2 PKCE、多租户红线、跨标签同步与安全头    | `.agents/rules/04-security-tenant.md`       |
| `@eagle/ai` 接入、会话隔离与人工确认工具       | `.agents/rules/05-ai-native.md`             |
| AI 功能交付验收清单（DoD）与测试门禁           | `.agents/rules/06-feature-dod-checklist.md` |

## 常用验证命令

```bash
pnpm check              # 全量硬门禁：契约零漂移 + Biome(零告警) + AntD 废弃扫描 + TypeScript 严格检查 + Vitest(含切片交互/架构/契约测试) + 全量构建
pnpm test:coverage      # 运行 Vitest 覆盖率校验（核心包覆盖率底线门禁）
pnpm build:packages     # 使用 rslib 构建 5 个可发布底座包（ESM + .d.ts）
pnpm lint               # Biome 静态检查与格式校验
pnpm run lint:antd      # @ant-design/cli 扫描全仓 AntD v6 废弃 API 与最佳实践违规
pnpm typecheck          # 全仓 TypeScript 严格检查
pnpm test               # 运行单测、MSW 契约测试与跨模块架构边界门禁测试
pnpm test:arch          # 仅运行跨模块架构边界门禁测试
pnpm test:e2e           # 运行 Playwright 端到端冒烟与认证韧性测试（默认独立端口 :3100）
pnpm test:visual        # 仅运行浅/深色/紧凑密度/窄屏视觉回归快照对比
pnpm test:visual:update # 更新 Playwright 视觉回归基线快照
pnpm check:backend      # 真实后端网关、OAuth2 OIDC 与 OpenAPI 联调一键诊断
pnpm gen:api            # 从本地离线快照生成 OpenAPI TS 类型、错误码常量、AI 索引与 @eagle/contracts（支持 --from-backend / --from-gateway / --check）
pnpm publish:static:dry # 预览静态产物 CDN/OSS 缓存策略发布计划
pnpm dev                # 本地一体化启动中台（MSW Dev Mock 开箱可体验）
pnpm dev:mf             # 同时启动基座(:3000)与远程模块(:3001)，验证 MF 2.0 运行期远程热插拔
```
