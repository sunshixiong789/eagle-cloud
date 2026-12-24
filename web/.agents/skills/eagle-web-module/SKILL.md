---
name: eagle-web-module
description: 在 eagle-cloud-web 中新增或维护业务微模块（本地或 MF 2.0 远程）、遵循 FSD Lite 垂直切片规范、接入后端 OpenAPI 契约、编写 MSW Mock 与注册 @eagle/ai 上下文/工具的标准流程。
---

# Eagle Cloud Web 业务微模块开发指南

所有命令与路径均相对于前端工程根目录<!-- monorepo-only:start -->（全栈仓库中的 `web/`；若在仓库根目录执行，请统一改为 `pnpm --dir web <cmd>` 或使用根 `Makefile` 目标）。涉及接口变更时先按上级契约同步规则在根目录执行 `make api`<!-- monorepo-only:end -->。

## 1. 使用脚手架创建模块

```bash
# 阶段一：本地 Monorepo 业务模块（生成到 modules/<name>）
pnpm scaffold:module --name=order --title="订单中心"

# 阶段二：独立可部署的 MF 2.0 远程微应用（生成到 apps/<name>）
pnpm scaffold:module --name=billing --title="计费中心" --mode=remote --port=3002
```

## 2. 模块内部目录规范（外层 DDD 边界 + 内层 FSD Lite）

遵循 `.agents/rules/01-architecture-mf.md`，模块内部仅保留浅层垂直切片，**不引入完整 FSD 的 `widgets/entities/processes` 分层，也不引入重型 DDD 的 `Entity Class / Repository`**：

```text
src/
├── index.ts                # 唯一出口：导出 AppModule（routes / menus / locales / aiTools）
├── locales.ts              # 中英文词条
├── shared/                 # ≥2 个 feature 复用时才按需创建
└── features/<slice>/       # 垂直业务切片（禁止跨 slice 互引）
    ├── *Page.tsx           # 页面编排
    ├── components/         # 本切片私有子组件
    ├── api.ts              # 本切片私有接口与 TanStack Query Hooks
    ├── schema.ts           # Zod v4 校验与类型
    └── domain.ts           # 【仅复杂计算/状态机按需创建】纯 TS（禁止 import react/antd/@eagle/ui）+ *.test.ts
```

## 3. 接入后端 API 契约与 MSW Mock

1. **先查低 Token 契约索引**：阅读 `contracts/API_INDEX.md` 与对应 `contracts/domains/<slug>.md`，确认网关路径、权限（`x-eagle-auth`）、分页（`x-eagle-pagination`）、幂等（`x-eagle-idempotent`）与错误码（`x-eagle-errors`），再按需查阅 `packages/contracts/src/generated/{auth,system}.d.ts`。
2. **零手写 DTO**：平台公共域接口定义在 `packages/api-sdk/src/<domain>.api.ts`；垂直业务域私有接口内聚在 `modules/<domain>/src/features/<slice>/api.ts`。DTO 一律从 `AuthSchemas` / `SystemSchemas` 派生，优先复用 `systemContractClient` / `authContractClient` 与 `EAGLE_ERROR_CODE`，遵循零 `ApiResult` 包装、零内联 Mock 分支。
3. **契约同步与漂移检查**：<!-- monorepo-only:start -->从全栈仓库根目录执行 `./gradlew updateOpenApiContracts` 后，前端执行 `pnpm gen:api --from-backend` 同步离线快照、`.d.ts`、`error-codes.ts`、`contracts/API_INDEX.md`；CI / 提交前通过 `pnpm gen:api --from-backend --check` 核对两端产物（独立模板使用 `pnpm gen:api --check`）。<!-- monorepo-only:end -->本地离线重新生成与漂移检查统一执行 `pnpm gen:api` 与 `pnpm gen:api --check`（如需对接外部后端目录，可传 `--from-backend=<path>`）。
4. **契约化 MSW Mock**：在 `packages/mocks/src/handlers.ts`（或领域 handler 文件）添加带显式 DTO 返回类型的 MSW 处理器，并在 `tests/openapi-contract.test.ts` 中覆盖 OpenAPI 3.1 Schema 校验。

## 4. 页面开发与 UI 一致性检查清单

- **先读视觉契约**：新增或改版任何页面前，先阅读前端工程根目录 `DESIGN.md`<!-- monorepo-only:start -->（全栈仓库即 `web/DESIGN.md`）<!-- monorepo-only:end -->与 `.agents/rules/03-ui-tailwind-antd.md`，并用 `pnpm exec antd info / token / semantic` 核验 AntD v6 API。
- **标准 CRUD 列表页骨架**：统一采用 `PageContainer`（仅放主操作按钮）+ `FilterBar` + `EagleTable`（自动完成 0-based / 1-based 换算）+ `FormDrawer`（固定吸底按钮）+ `useTableQueryState`（URL 参数同步）。
- **仪表盘与状态展示**：KPI 卡片统一用 `StatCard`，业务状态统一用 `StatusBadge`，异步区块统一用 `QueryState` 承接骨架屏/错误重试/空态；严禁硬编码脱离主题的颜色类。
- **表单校验与图表上传**：表单校验优先使用 `createContractZodRules<TRequest>()`（或 `createZodRule` / `createZodFieldRules`）将 Zod v4 规则锁死到后端请求 DTO；图表从 `@eagle/ui/chart` 引入 `<EagleChart>`（AntV G2 v5），文件上传使用 `<EagleUpload>`（对齐 201/202 暂存轮询与 `EAGLE_ERROR_CODE.RECOVERY_EXHAUSTED`）。
- **AI 原生集成**：如需接入全局 AI Copilot，通过 `useRegisterAiContext` 提供脱敏页面摘要，并通过 `useRegisterAiTool` 注册带 RBAC 与 `riskLevel` 标记的受控动作。

## 5. 验收门禁

```bash
pnpm check && pnpm test:coverage
```
