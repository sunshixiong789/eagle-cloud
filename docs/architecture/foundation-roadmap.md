# Eagle Cloud Web 前端底座架构评估与演进蓝图

> 面向 [`eagle-cloud`](../easy-mind/eagle-cloud)（Spring Boot 4 / Spring Modulith / Spring Authorization Server / Gateway WebMVC）的前端开发底座评审、缺口诊断与两期落地路线图。
> 本文档固化 `/grill-me` 架构对齐的全部关键决策，作为后续分期编码与质量验收的唯一真源。

---

## 一、核心架构决策摘要（ADR 基线）

| 决策维度                  | 锁定方案                                                                                                                                                                                                                 | 关键取舍与对齐理由                                                                                                                   |
| ------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------ | ------------------------------------------------------------------------------------------------------------------------------------ |
| **1. 底座复用与消费模式** | **混合模式**：核心底座包（`@eagle/core`、`@eagle/ui`、`@eagle/ai`、`@eagle/config`、`@eagle/api-sdk`）发私服 npm（`rslib` 构建 + Changesets），同时提供业务项目模板导出脚手架                                            | 镜像后端 `eagle-bom / Starter` 发私服 + `exportProjectTemplate`；本仓内用 `workspace:*` 零延迟迭代，派生业务仓可平滑消费底座版本升级 |
| **2. 生产部署形态**       | **极简静态产物部署**：非 root Nginx 多阶段容器 + Docker Compose（衔接后端网关/WS 反代）+ 启动期 `env-config.js` 注入 + CDN/OSS 静态发布脚本                                                                              | 不引入 Node.js BFF、不建设 K8s Helm 与复杂灰度发布体系；服务端边界（密钥、AI 编排、鉴权）全部收口在 `eagle-cloud` 网关与后端服务     |
| **3. AI 原生底座定位**    | **分层渐进式 `@eagle/ai` + 研发态 `.agents/` 规范**：协议可插拔（兼容 SSE / Spring AI / Vercel AI Stream / AG-UI）、多租户会话隔离、`AppModule` 声明只读页面上下文与受控 Tool Calling（RBAC + 人工确认）                 | 规避“纯侧边栏聊天挂件”的无联动缺陷，也规避重型工作流画布/无约束动态生成 UI 的过度复杂与越权风险                                      |
| **4. 缺失能力选型补齐**   | **全盘采纳现代中台组合**：Vercel AI SDK（`ai` / `@ai-sdk/react`）+ `@ant-design/x`（或 AntD v6 轻封装）+ AntD v6 `Form` / Zod v4 校验桥接 + `i18next` / `react-i18next` + AntV（`@antv/g2` v5 + `@antv/gpt-vis`）+ `msw` | 与现有 React 19 / AntD v6 / Tailwind v4 / Zod v4 / Biome 栈高度契合；AntV 与 AntD 视觉同源，且 `@antv/gpt-vis` 原生适配 AI 流式出图  |
| **5. 建设范围与节奏**     | **两期推进**：一期打牢全部平台级技术底座；二期补齐对齐 `eagle-system-service` 9 模块的完整开箱系统管理页面                                                                                                               | 优先消除安全、部署、AI、可观测、文件存储与契约测试等底层断层，避免在脆弱底座上铺页面                                                 |

---

## 二、现有技术选型评估与现状诊断

### 2.1 已验证优势（保持不动）

- **框架与构建**：React 19 + TypeScript 5.9 (Strict) + Rsbuild 2 (Rspack) + Module Federation 2.0，与后端 Spring Modulith“先模块化单体、后按需拆分”的演进架构完全镜像。
- **样式与主题**：Ant Design v6（原生 CSS 变量 + `<StyleProvider layer>`）+ Tailwind CSS v4（`@layer theme, base, antd, components, utilities;` 严格隔离）+ 三态暗黑模式（`system`/`light`/`dark`）。
- **状态与校验**：React Router v7 + TanStack Query v5 + Zustand v5 + Zod v4。
- **后端契约对齐基线**：无 `ApiResult` 包装、0-based `Page<T>` 分页自动换算、OAuth2 PKCE + `sms_code` + `tenant_switch` 换票重签 JWT、仅 `ROLE_super_admin` 显式透传 `X-Tenant-Id`、STOMP `/system/ws-stomp` 租户隔离订阅。
- **工程门禁雏形**：pnpm Workspace + Turborepo + Biome + Vitest + `tests/architecture-boundary.test.ts` 跨模块静态边界守卫 + `scripts/scaffold-module.mjs` 模块脚手架。

### 2.2 代码实测发现的 6 大缺口与隐患

| 领域                        | 现状问题（基于源码核查）                                                                                                                                                                                                             | 对标后端能力 / 生产风险                                                                                                                                                     |
| --------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------ | --------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| **1. 部署与运行期配置**     | 无 Dockerfile / Nginx / Compose / CDN 发布脚本；`apps/shell/src/modules/bootstrap-modules.ts` 直接读取构建期 `import.meta.env.PUBLIC_*`                                                                                              | 无法实现“一次构建、多环境部署”；远程 MF 2.0 `mf-manifest.json` 缺乏禁缓存策略与动态清单配置                                                                                 |
| **2. AI 原生底座**          | 仓库内完全空白；同时缺少前端 `.agents/rules` 与 `.agents/skills`                                                                                                                                                                     | 无法承载企业级 Copilot / 业务上下文感知 / 受控动作执行；AI 编程助手缺少前端架构红线约束                                                                                     |
| **3. 认证安全与 HTTP 细节** | `token-storage.ts` 将 Token 存 `sessionStorage` 且无跨标签页同步；`performOAuthLogout` 未走后端会话撤销；`http-client.ts` 注释声明注入 `Accept-Language` 但代码缺失，且缺 `Idempotency-Key`、`traceparent` 与 `Deprecation` 默认提示 | 切换租户或登出时多标签页状态撕裂；后端双语错误码与请求幂等、全链路追踪无法端到端打通                                                                                        |
| **4. 后端已有能力断层**     | 无 `system.file` 文件上传/下载能力；无统一图表与表单 Zod 桥接；`locale-store.ts` 为简易键值表（缺插值、复数、日期本地化）；`modules/system` 仅含 Dashboard / Dict / TenantOverview 3 页                                              | 后端 `oss-minio.md` 具备 201/202 暂存轮询、`Idempotency-Key` 防重、配额错误码与流式下载；`eagle-system-service` 已有 9 个业务模块，前端缺失用户/角色/审计日志/文件/公告管理 |
| **5. 前端可观测与错误治理** | 无 W3C `traceparent` 注入；无分级 `ErrorBoundary`；无 Web Vitals / JS 异常 / MF 降级指标上报接口；无统一 HTTP 错误码 UX 映射                                                                                                         | 后端已完备 OTLP Tracing + Prometheus + Loki，前端出错无法关联后端 `traceId` 快速定位                                                                                        |
| **6. 测试、Mock 与 CI**     | Dev Mock 通过 `if (isMockMode)` 硬编码散落在 `packages/api-sdk/src/*.api.ts`；无 GitHub Actions CI；无 Playwright E2E；无 OpenAPI 契约漂移检测                                                                                       | Mock 代码污染生产 SDK；缺乏对标后端 `eagle-smoke-test` 的端到端防回归验证                                                                                                   |

---

## 三、目标技术栈矩阵（保留 + 新增）

| 能力层             | 现有选型（保留）                       | 新增 / 升级选型                                                                                                                                          | 关键职责                                                                                                       |
| ------------------ | -------------------------------------- | -------------------------------------------------------------------------------------------------------------------------------------------------------- | -------------------------------------------------------------------------------------------------------------- |
| **核心框架与构建** | React 19 + TS 5.9 + Rsbuild 2 + MF 2.0 | **`@rslib/core`**（公共包构建）+ **Changesets**                                                                                                          | 支撑 `packages/*` 双态消费（本仓源码直连 + 私服 npm ESM/DTS 产物发布）                                         |
| **UI 与设计系统**  | Ant Design v6 + Tailwind CSS v4        | **`@ant-design/x`**（兼容时启用，否则薄封装 AntD v6）+ **AntD Form / Zod v4 校验桥接** + **`@antv/g2` v5**（直接封装底层，避开 React 19 包装库兼容风险） | 补齐 AI 对话组件、复杂表单 Zod 统一校验、AntD 同源暗黑联动 `<EagleChart>`、`<EagleUpload>`                     |
| **AI 原生运行时**  | —                                      | **`ai` + `@ai-sdk/react`**（自定义 Transport 适配器）+ **`@antv/gpt-vis`** + 流式 Markdown 渲染                                                          | 协议中立流式引擎（SSE / Spring AI / Vercel AI Stream / AG-UI）、多租户隔离、工具调用编排与 AI 对话流式图表渲染 |
| **国际化（i18n）** | 简易 `locale-store.ts`                 | **`i18next` + `react-i18next`**                                                                                                                          | 命名空间按模块/远程微前端懒挂载、参数插值、联动 AntD `ConfigProvider` 与 HTTP `Accept-Language`                |
| **Mock 与测试**    | Vitest + 架构边界测试                  | **`msw`** + **`@testing-library/react`** + **`@playwright/test`**                                                                                        | 剥离 SDK 内硬编码 Mock；覆盖核心单测、组件单测与端到端冒烟                                                     |
| **交付与 CI**      | pnpm + Turborepo + Biome               | **Nginx (unprivileged) + Docker Compose + GitHub Actions**                                                                                               | 静态安全镜像、启动期 `env-config.js`、OSS/CDN 发布脚本、PR 全量门禁                                            |

> **MF 2.0 单例共享扩展约束**：在 `packages/config/src/rsbuild-preset.ts` 的 `createEagleMfShared` 中，后续新增的 `i18next`、`react-i18next`、`@eagle/ai` 必须同步注册为 `singleton: true`，确保主基座与远程微模块共享同一套语言包与 AI Copilot 上下文注册中心。

---

## 四、目标仓库与分层拓扑

严格维持单向依赖门禁（由 `tests/architecture-boundary.test.ts` 持续校验）：

```text
apps/*  ──▶  modules/*  ──▶  packages/{ui, ai, api-sdk}  ──▶  packages/core
                                    ▲
                   (禁止兄弟模块互引、禁止 packages/* 反向依赖上层、
                    禁止 @eagle/core 依赖 @eagle/ui / @eagle/ai / @eagle/api-sdk)
```

目标目录演进结构：

```text
eagle-cloud-web/
├── .agents/                         # [一期] 镜像后端的研发态 AI 规范体系
│   ├── rules/                       # 分场景前端架构、样式、安全、契约、AI 组件红线
│   └── skills/                      # 新建模块、接入 OpenAPI、接入 AI Tool 的标准 Skill
├── .github/workflows/               # [一期] CI 门禁、Playwright 冒烟、私服发包流水线
├── deploy/                          # [一期] 极简静态部署资产
│   ├── docker/
│   │   ├── Dockerfile               # 多阶段构建 + nginxinc/nginx-unprivileged 非 root 镜像
│   │   ├── nginx.conf.template      # SPA fallback、CSP/安全头、静态长缓存、mf-manifest 禁缓存、网关/WS 反代
│   │   └── entrypoint.sh            # 启动期从环境变量生成 /env-config.js
│   ├── docker-compose.yml           # 前端静态服务 + 衔接后端网关/单体的开箱编排
│   └── scripts/publish-static.mjs   # 面向 CDN / MinIO / OSS 的静态产物与缓存策略发布脚本
├── docs/architecture/
│   └── foundation-roadmap.md        # 本文档
├── packages/
│   ├── config/                      # 共享 TSConfig、网关代理、MF 2.0 单例共享、rslib 公共配置
│   ├── core/                        # 纯底座核心（新增 runtime-config、telemetry/traceparent、BroadcastChannel 同步、i18next 核心、AI 契约类型）
│   ├── api-sdk/                     # 对齐后端真实 DTO（新增 file.api.ts、auth/userrole/log/announcement API；剥离硬编码 Mock）
│   ├── ui/                          # 共享设计系统（新增 EagleUpload、EagleChart、ZodFormBridge、ErrorBoundary、AI 触发入口插槽）
│   └── ai/                          # [一期] AI 原生底座包（协议适配器、Copilot 抽屉、Cmd+K、PageContext/Tool 注册表与人工确认卡）
├── mocks/                           # [一期] MSW Handlers（按领域组织，Dev 与测试共用）
├── apps/
│   └── shell/                       # 主基座（接入 runtime-config、全局 Copilot 抽屉、ErrorBoundary、动态 MF 清单）
├── modules/
│   ├── system/                      # [二期补齐] 用户/角色、租户成员、操作/登录日志、文件中心、公告中心、个人中心
│   └── ops-remote/                  # MF 2.0 远程微模块示范
├── e2e/                             # [一期] Playwright E2E 冒烟测试（登录/切租户/字典/上传/MF 降级/AI 抽屉）
└── scripts/
    ├── generate-api-sdk.mjs         # OpenAPI 生成 + 契约漂移检查模式（--check）
    ├── scaffold-module.mjs          # 业务模块脚手架（支持 --with-ai-tools 模板选项）
    └── export-project-template.mjs  # [一期] 一键导出派生业务项目模板（镜像后端 exportProjectTemplate）
```

---

## 五、一期实施计划：平台级技术底座（核心优先级）

一期聚焦 **6 个独立可验收的工程包**，建议按以下依赖顺序分批落地，每完成一批即通过 `pnpm check` 门禁验收：

### P1.1 认证、HTTP 通信与可观测性加固（`@eagle/core`）

- **运行期配置模块（`runtime-config.ts`）**：统一读取 `window.__EAGLE_RUNTIME_CONFIG__`（容器启动期注入）→ 回落 `import.meta.env.PUBLIC_*` → 默认值，彻底解耦构建产物与部署环境。
- **跨标签页会话同步**：在 `auth-store.ts` 与 `token-storage.ts` 中引入 `BroadcastChannel('eagle.auth')`，登录、切租户（`tenant_switch`）、登出、Token 刷新全标签页实时同步；完善登出时清理凭证并支持调用后端注销/吊销端点。
- **HTTP 客户端补全（`http-client.ts`）**：
  - 自动注入当前语言头 `Accept-Language: zh-CN | en-US`；
  - 支持显式传入或自动生成 `Idempotency-Key`；
  - 为每个请求生成并注入 W3C `traceparent`（`00-<32hex>-<16hex>-01`），并将后端返回的 `X-Trace-Id` / `X-Request-Id` 绑定到 `EagleApiError`；
  - 接入 `Deprecation` / `Sunset` 默认非侵入式开发期提示或可观测埋点。
- **可观测与错误治理（`telemetry/`）**：
  - 统一错误上报适配器接口 `TelemetryReporter`（默认 Console，可插拔接入 Sentry / OTLP HTTP / 自建埋点），采集 JS 未捕获异常、Promise Rejection、MF 远程模块加载失败与 Web Vitals（LCP / INP / CLS）；
  - 在 `@eagle/ui` 提供分级 `PageErrorBoundary` 与全局错误通知格式化器（对 401/403/409/429/503 给出一致提示，附带一键复制 `traceId`）。

### P1.2 国际化升级与 MSW 网络层 Mock（`@eagle/core` + `@eagle/api-sdk` + `mocks/`）

- 用 `i18next` + `react-i18next` 升级 `locale-store.ts`，保留 `AppModule.locales` 向后兼容注册方式，支持按模块 `namespace` 动态加载、变量插值，并在 `EagleThemeProvider` 中同步切换 AntD `ConfigProvider` 的 `zhCN` / `enUS` 语言包。
- 引入 **MSW（Mock Service Worker）**：将 `packages/api-sdk/src/*.api.ts` 中的 `if (isMockMode)` 分支与 `mock-data.ts` 迁移至 `mocks/handlers/*`，仅在运行期配置 `enableMock=true`（开发环境）或测试环境启动拦截，保证生产 SDK 纯净且与 OpenAPI 契约 100% 一致。

### P1.3 文件存储、图表与表单校验底座（`@eagle/api-sdk` + `@eagle/ui`）

- **文件存储 SDK + `<EagleUpload>`（严格对齐后端 `oss-minio.md`）**：
  - 每次上传自动生成合规 `Idempotency-Key`（丢失响应时支持同键重试防重）；
  - 正确处理 `201 Created`（已发布）与 `202 Accepted`（已暂存待发布，按 `Retry-After` 轮询 `GET /api/files/{id}/info` 直至 200 发布或 409/40010 停止并提示联系运维）；
  - 针对 `40003`（超限）、`40009`（幂等冲突）、`40011`（租户配额不足）、`40013`（并发上传已满）提供清晰文案与重试引导；
  - 封装安全流式下载（携带 Bearer Token 的 Blob 下载）与元数据预览。
- **数据可视化 `<EagleChart>`**：直接基于框架无关的 **`@antv/g2` v5** 核心做薄封装（不直接引入 `@ant-design/charts` / `@ant-design/plots` 避免 React 19 peerDep 与旧 reconciler 风险），内置 `autoFit: true` / `ResizeObserver` 自适应、订阅 `useThemeStore` 自动切换 `classic` / `classicDark` 主题，并支持纯声明式 G2 `spec` 驱动与空态/加载态。
- **Zod v4 表单校验桥接**：提供 `zodValidator(schema)` 工具函数直接挂载到 AntD v6 `Form.Item` `rules`，使同一份 Zod Schema 同时服务于 API 响应校验、表单提交校验与 AI Tool 参数校验。

### P1.4 极简静态部署方案与动态远程清单（`deploy/` + `apps/shell`）

- **运行期 `env-config.js` 机制**：`apps/shell/index.html` 引入 `<script src="/env-config.js"></script>`（容器启动时由 `entrypoint.sh` 根据环境变量动态渲染，本地开发提供默认空占位）。
- **动态 MF 2.0 远程注册表**：远程模块清单支持通过 `window.__EAGLE_RUNTIME_CONFIG__.remotes`（或静态 `/remotes.json`）声明，无需改代码重编基座即可增删或切换远程模块地址。
- **非 root Nginx 容器镜像（`deploy/docker/Dockerfile`）**：
  - 多阶段构建（pnpm + turbo build → `nginxinc/nginx-unprivileged`）；
  - `nginx.conf.template` 内置：SPA `try_files` 路由回退、`index.html` / `env-config.js` / `mf-manifest.json` 严格 `Cache-Control: no-cache, no-store`、带 hash 静态资源 `immutable` 长缓存、安全响应头（`CSP`、`X-Content-Type-Options`、`Referrer-Policy`、`Permissions-Policy`）、以及面向后端网关和 `/system/ws-stomp` WebSocket 的反代模板（含 `client_max_body_size` 对齐后端 `EAGLE_FILE_MAX_SIZE_MB + 2M`）。
- **Docker Compose 与 CDN/OSS 发布脚本**：提供可直接联动后端 `eagle-services/docker-compose.yml` 的前端 Compose 文件，以及面向静态对象存储的 `deploy/scripts/publish-static.mjs`。

### P1.5 AI 原生底座（`@eagle/ai`）与研发态规范（`.agents/`）

- **运行期 `@eagle/ai` 分层设计**：
  - **协议适配层（`transport/`）**：基于 Vercel AI SDK（`ai` / `@ai-sdk/react`）封装 `EagleAiTransport`，默认兼容 OpenAI-compatible SSE / Vercel AI UI Stream / Spring AI 流式事件，自动复用 `@eagle/core` 的 Bearer Token、401 刷新、`Accept-Language`、`traceparent` 与 `AbortController`。
  - **多租户会话隔离**：会话历史与上下文强绑定 `(userId, tenantId)`，监听租户切换与登出事件，切换租户时自动隔离/切换会话列表，严防跨租户 Prompt 与历史泄露。
  - **模块感知与受控 Tool Calling 协议（扩展 `AppModule`）**：
    - `aiContext`：业务页面通过 Hook（如 `useRegisterAiContext`）声明当前视图的只读脱敏摘要（筛选条件、当前选中实体 ID/名称）；
    - `aiTools`：模块注册可执行前端动作（含 Zod v4 入参 Schema、所需 `roles`/`permissions`、以及 `riskLevel: 'read' | 'write'`）；
    - **安全执行守卫**：`read` 类动作校验 RBAC 后可自动执行；`write` 类动作（如表单写入、触发删除/审批）强制渲染**人工确认卡片（Human-in-the-loop）**，由用户显式点击确认后才执行。
  - **交互壳层（`components/`）**：全局可唤起 Copilot 抽屉 + `Cmd/Ctrl+K` 快捷命令栏，支持流式 Markdown / 代码块 / **`@antv/gpt-vis` 流式容错图表渲染** / 思维链（Reasoning）折叠 / 引用溯源 / 建议追问，主题自动跟随 `EagleThemeProvider`。
  - **可插拔开关与 Mock 模式**：当后端尚未部署 AI 端点时，支持通过 `enableAi` 开关控制入口显隐，并在 Dev Mock（MSW）下内置流式模拟演示（含只读查询与写操作确认卡完整闭环）。
- **研发态 `.agents/` 规范体系（镜像后端）**：
  - 拆分 `.agents/rules/`（`00-core.md`、`01-architecture-mf.md`、`02-api-contract.md`、`03-ui-tailwind-antd.md`、`04-security-tenant.md`、`05-ai-native.md`）；
  - 新增 `.agents/skills/`（新增微模块指南、OpenAPI 契约接入、为页面接入 `@eagle/ai` 上下文与工具）。

### P1.6 工程发包、模板导出与 CI / E2E 门禁

- **混合复用链路**：
  - 为 `packages/{core,ui,ai,api-sdk,config}` 补齐 `rslib` 产物构建配置与 `exports` 条件导出（本仓开发走源码/typecheck，发包时输出标准 ESM + `.d.ts`）与 Changesets 版本管理配置；
  - 新增 `scripts/export-project-template.mjs`（镜像后端 `exportProjectTemplate`），一键导出面向下游业务团队的干净项目仓库骨架，并支持在 CI 中跑端到端模板校验。
- **自动化门禁（`.github/workflows/ci.yml` + `e2e/`）**：
  - PR 门禁：`pnpm lint` → `pnpm typecheck` → `pnpm test`（含架构边界与单测）→ `pnpm build` → Playwright E2E 核心冒烟（登录、切租户、字典 CRUD、文件上传 201/202、MF 2.0 远程挂载与降级、AI Copilot 抽屉流式与确认卡）；
  - 增强 `scripts/generate-api-sdk.mjs --check`，用于联调环境检测 OpenAPI 契约漂移；
  - 升级 `tests/architecture-boundary.test.ts`：补充 `@eagle/ai` 分层边界校验与 MF 2.0 共享依赖一致性校验。

---

## 六、二期实施计划：对齐 `eagle-system-service` 完整系统管理开箱页

在一期平台级底座稳固后，二期将 `modules/system` 补齐为完整对齐后端 9 个 Spring Modulith 模块的企业级开箱中台（均基于一期封装的 `EagleTable`、Zod 表单桥接、`EagleUpload`、`EagleChart` 与 `i18next` 实现）：

| 后端模块 (`com.eagle.system.*` / `auth`) | 前端对应域与页面                                         | 核心能力要点                                                                                                                     |
| ---------------------------------------- | -------------------------------------------------------- | -------------------------------------------------------------------------------------------------------------------------------- |
| `userrole`                               | **用户管理** & **角色权限管理**                          | 用户列表（遵循后端成员分页与角色批量加载契约）、创建/启停/分配角色、角色增删改（兼容 `20020` 角色被引用 409 提示）、授权快照查看 |
| `tenant`                                 | **租户管理 & 成员治理**（增强现有 `TenantOverviewPage`） | 租户 CRUD、成员列表、邀请/移除成员、指定 Owner、跨租户超管透视入口                                                               |
| `log`                                    | **审计日志中心**                                         | 操作日志、登录日志多维筛选、请求耗时/异常详情抽屉（含 `traceId` 展示）与统计趋势图表（`<EagleChart>`）                           |
| `file`                                   | **文件管理中心**                                         | 结合 `<EagleUpload>` 的上传队列、暂存恢复态展示、元数据搜索、预览/流式下载、软删除与租户配额可视化                               |
| `message`                                | **公告与站内消息管理**                                   | 公告发布与历史管理（联动 `/topic/tenants/{tenantId}/announcements` 实时推送）、消息中心管理页                                    |
| `eagle-auth-service`                     | **个人中心与安全设置**                                   | 个人资料、修改密码、手机号换绑、当前登录会话列表与主动下线                                                                       |

---

## 七、分阶段验收标准

### 一期完成标志（Definition of Done）

1. **构建与门禁全绿**：`pnpm check`（Biome + TypeScript Strict + Vitest 含扩展后的架构边界测试 + 全仓 Build）与 Playwright 冒烟测试全部通过。
2. **多环境一次构建**：使用 `deploy/docker/Dockerfile` 打出的同一份静态镜像，仅通过修改环境变量即可在 Dev / Staging / Prod 指向不同网关与 MF 2.0 远程地址，且 `mf-manifest.json` 响应头为禁缓存。
3. **AI 原生闭环可演示**：在任意页面通过快捷键或按钮唤起 `@eagle/ai` Copilot，流式对话正常，切租户自动隔离会话，页面上下文正确注入，只读工具自动执行且写工具必须经人工确认后触发。
4. **复用链路可执行**：`packages/*` 支持独立产出 npm 可发布包，且 `export-project-template.mjs` 导出的新项目可独立完成 `pnpm install && pnpm check`。

### 二期完成标志

1. 对接真实 `eagle-monolith-service` 与 `eagle-gateway-service + auth + system` 两种后端形态，全套系统管理开箱页无 Mock 依赖端到端跑通。
2. 中英文切换（含后端双语错误提示）与浅色/深色/跟随系统三态在全部新增页面及图表组件下无样式错位。
