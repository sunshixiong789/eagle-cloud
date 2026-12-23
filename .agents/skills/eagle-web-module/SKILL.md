---

name: eagle-web-module
description: 在 eagle-cloud-web 中新增或维护业务微模块（本地或 MF 2.0 远程）、遵循 FSD Lite 垂直切片规范、接入后端 OpenAPI 契约、编写 MSW Mock 与注册 @eagle/ai 上下文/工具的标准流程。
---

# Eagle Cloud Web 业务微模块开发指南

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

1. 平台公共域接口定义在 `packages/api-sdk/src/<domain>.api.ts`；垂直业务域私有接口内聚在 `modules/<domain>/src/features/<slice>/api.ts`（均遵循零 `ApiResult` 包装、零内联 Mock 分支）。
2. 如后端网关已运行，可执行 `pnpm gen:api` 同步 OpenAPI 类型。
3. 在 `packages/mocks/src/handlers.ts` 添加对应的 MSW 网络层处理器（`@eagle/mocks`），供主基座、远程微应用独立预览与 Vitest / Playwright 三端复用。

## 4. 页面开发与 UI 一致性检查清单

- **先读视觉契约**：新增或改版任何页面前，先阅读根目录 `DESIGN.md` 与 `.agents/rules/03-ui-tailwind-antd.md`，并用 `pnpm exec antd info / token / semantic` 核验 AntD v6 API。
- **标准 CRUD 列表页骨架**：统一采用 `PageContainer`（仅放主操作按钮）+ `FilterBar` + `EagleTable`（自动完成 0-based / 1-based 换算）+ `FormDrawer`（固定吸底按钮）+ `useTableQueryState`（URL 参数同步）。
- **仪表盘与状态展示**：KPI 卡片统一用 `StatCard`，业务状态统一用 `StatusBadge`，异步区块统一用 `QueryState` 承接骨架屏/错误重试/空态；严禁硬编码脱离主题的颜色类。
- **表单校验与图表上传**：表单校验使用 `createZodRule` / `createZodFieldRules` 复用 Zod v4 Schema；图表从 `@eagle/ui/chart` 引入 `<EagleChart>`（AntV G2 v5），文件上传使用 `<EagleUpload>`（对齐 201/202 暂存轮询）。
- **AI 原生集成**：如需接入全局 AI Copilot，通过 `useRegisterAiContext` 提供脱敏页面摘要，并通过 `useRegisterAiTool` 注册带 RBAC 与 `riskLevel` 标记的受控动作。

## 5. 验收门禁

```bash
pnpm lint:fix && pnpm run lint:antd && pnpm check
```
