# 01 · Monorepo 分层、FSD Lite 模块规范与 Module Federation 2.0

## 1. Monorepo 三层单向拓扑（由 `tests/architecture-boundary.test.ts` 强制守护）

- **严格单向分层**：`apps/* -> modules/* -> packages/{ui, ai, api-sdk, mocks} -> packages/core`
- **绝对禁止**：
  - 禁止兄弟业务模块 `modules/A` 直接 `import` `modules/B` 的任何代码或依赖；禁止兄弟应用 `apps/A` 直接依赖或导入 `apps/B`（远程应用与基座保持物理隔离）；跨模块协作统一使用 `@eagle/core` 的 `eagleEventBus` 或路由跳转。
  - 禁止 `packages/*` 反向依赖 `modules/*` 或 `apps/*`。
  - 禁止 `@eagle/core` 依赖 `@eagle/ui`、`@eagle/ai`、`@eagle/api-sdk` 或 `@eagle/mocks`。
  - 禁止在任何 `package.json` 中使用 `"latest"`，共享依赖版本统一收口到 `pnpm-workspace.yaml` 的 `catalog:`。
- **应用与模块分界**：有独立 `rsbuild.config.ts` / 独立部署流水线的 MF 2.0 远程应用放 `apps/*`；纯源码直装的本地业务微模块放 `modules/*`。
- **新增业务模块/远程应用**：一律使用脚手架 `pnpm scaffold:module --name=<kebab-name> --title="<中文名>" [--mode=remote --port=3002]`，禁止手工复制旧模块目录。

## 2. 模块内部架构：外层轻量 DDD 边界 + 内层 FSD Lite（反过度设计）

- **核心原则**：采用 **「外层限界上下文（Monorepo `modules/*` / `apps/*`）+ 内层 FSD Lite 垂直切片（`src/features/<slice>/`）」**。
- **明确禁止过度设计**：
  - **禁止全盘照搬标准 7 层 FSD**：不在业务模块内拆分 `widgets/`、`entities/`、`processes/` 等易引发归属内耗的中间层（全局共享已在 `packages/*`，应用装配已在 `apps/shell`）。
  - **禁止照搬后端重型 DDD**：不在前端强行引入 `class Entity`、`Repository`、`ApplicationService` 与 `DTO/DO/VO` 三层映射；数据流统一保持 React 19 + TanStack Query 的不可变 Plain JSON + Zod v4 校验。
- **标准目录约定**（按需创建，不预建空目录）：

  ```text
  modules/<domain>/src/
  ├── index.ts              # 模块唯一出口（导出 AppModule：routes / menus / locales / aiTools）
  ├── locales.ts            # 模块中英文词条
  ├── shared/               # 仅当本模块 ≥2 个 feature 复用时再建（禁止外泄到其他模块）
  └── features/             # FSD Lite 垂直业务切片
      └── <slice>/          # 如 users/、audit-logs/、order-approval/
          ├── *Page.tsx     # 页面编排（薄壳）
          ├── components/   # 仅本切片使用的弹窗、抽屉、表单、表格列定义
          ├── api.ts        # 本切片私有接口与 TanStack Query Hooks / Query Keys
          ├── schema.ts     # Zod v4 表单/入参校验与类型定义
          └── domain.ts     # 【按需·仅复杂逻辑】纯 TS 规则/状态机/计算逻辑 + domain.test.ts
  ```
- **切片隔离与纯领域规则（由 `tests/architecture-boundary.test.ts` 门禁守护）**：
  - 禁止 `features/A` 直接 `import` 兄弟切片 `features/B` 的内部文件；跨切片复用一律上提到本模块 `src/shared/`，跨业务模块复用一律下沉到 `packages/*`。
  - **80/20 按需 `domain.ts`**：常规 CRUD / 列表 / 表单页面不需要 `domain.ts`；仅在复杂前端计算场景（权限矩阵、审批流编排、复杂计费试算、排班冲突检测、复杂状态机）下抽离 `domain.ts`（或 `domain/`），且**必须保持纯 TypeScript，禁止引入 `react`、`react-dom`、`antd` 或 `@eagle/ui`**，并配 Vitest 单测。

## 3. MF 2.0 单例共享与运行期配置

- **MF 2.0 单例共享**：跨微模块共享的运行时库（React、React Router、TanStack Query、Zustand、AntD、i18next、`@eagle/core`、`@eagle/ui`、`@eagle/ai`、`@eagle/api-sdk`）必须在 `packages/config/src/rsbuild-preset.ts` 的 `createEagleMfShared` 中统一维护为 `singleton: true`，且 `requiredVersion` 主版本须与 `pnpm-workspace.yaml` 的 `catalog:` 保持一致。
- **运行期配置**：所有环境相关参数（网关地址、OAuth ClientId、MF 远程清单、AI 开关与端点）必须从 `getRuntimeConfig()` 读取，禁止在业务代码中散落读取 `import.meta.env.PUBLIC_*`。
