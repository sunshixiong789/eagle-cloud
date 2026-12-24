# 多模块开发与 Module Federation 2.0 拆分实战指南

`eagle-cloud-web` 采用 **「先合后拆」** 的演进式微前端架构：

- **阶段一（默认推荐）**：业务域以纯源码态本地模块存放在 `modules/<domain>`，由 `apps/shell` 直接装配，享有毫秒级 HMR、全仓联合类型检查与零微前端运维成本。
- **阶段二（按需拆分）**：当某个业务域需要**独立发版、独立团队自治或物理隔离构建**时，无需重写业务代码，即可平滑迁移至 `apps/<domain>-remote`，通过 **Module Federation 2.0** 动态热挂载进主基座。

---

## 一、如何决策：留在 `modules/*` 还是拆到 `apps/*`？

| 维度           | 阶段一：本地模块 (`modules/<name>`)        | 阶段二：同仓远程微应用 (`apps/<name>-remote`)       | 阶段三：独立仓库远程/独立站（见[子系统指南](building-subsystems.md)） |
| -------------- | ------------------------------------------ | --------------------------------------------------- | --------------------------------------------------------------------- |
| **适用场景**   | 核心中台模块、1~3 个团队协作、同步发布节奏 | 发布频率明显高于主基座、独立灰度/回滚、大体积垂直域 | 独立产品线/事业部、代码权限隔离、不同后端微服务仓                     |
| **部署方式**   | 随 `apps/shell` 打包为一个静态产物         | 独立镜像 / 独立 CDN 目录，输出 `mf-manifest.json`   | 独立仓库 CI/CD，消费私服 `@eagle/*` 包                                |
| **热更新体验** | 极快（单进程全量 HMR）                     | 独立开发预览（自带 MSW）或 `dev:mf` 双进程联调      | 完全独立开发，联调时把 manifest URL 注入基座即可                      |
| **故障隔离**   | `PageErrorBoundary` 路由级隔离             | 5s 启动超时降级 + `RemoteErrorBoundary` 物理隔离    | 同左                                                                  |

> **工程建议**：永远先从阶段一（`modules/*`）开始。因为架构门禁 `tests/architecture-boundary.test.ts` 从第一天起就禁止了 `modules/A` 与 `modules/B` 的交叉引用，所以**任何遵守规范的本地模块天生具备随时拆出的条件**。

---

## 二、阶段一：在 Monorepo 内新建与开发本地业务模块

### 1. 一键生成标准模块骨架

严禁手工复制旧模块目录，统一使用脚手架：

```bash
pnpm scaffold:module --name=order --title="订单中心"
```

脚手架会在 `modules/order/` 下生成符合 **外层轻量 DDD 边界 + 内层 FSD Lite** 的目录结构：

```text
modules/order/
├── package.json                 # 包名 @eagle/module-order，依赖均走 workspace:* / catalog:
├── tsconfig.json
└── src/
    ├── index.ts                 # 唯一出口：导出 AppModule（routes / menus / locales / aiTools）
    ├── locales.ts               # 中英文多语言词条
    ├── shared/                  # 【按需】仅本模块 ≥2 个 slice 复用时创建，严禁外泄
    └── features/                # FSD Lite 垂直业务切片（禁止跨 slice 互引）
        └── orders/
            ├── OrderListPage.tsx # 页面编排（薄壳）
            ├── components/       # 本切片私有子组件、弹窗、抽屉
            ├── api.ts            # 本切片私有接口与 TanStack Query Hooks
            ├── schema.ts         # Zod v4 校验与类型（绑定后端请求 DTO）
            └── domain.ts         # 【按需·仅复杂计算/状态机】纯 TS（禁引 react/antd/@eagle/ui）+ domain.test.ts
```

### 2. 在主基座中注册本地模块

1. 在 `apps/shell/package.json` 的 `dependencies` 中加入：

   ```json
   "@eagle/module-order": "workspace:*"
   ```
2. 执行 `pnpm install` 链接 Workspace。
3. 在 [apps/shell/src/modules/bootstrap-modules.ts](../apps/shell/src/modules/bootstrap-modules.ts) 中注册模块：

   ```ts
   import orderModule from '@eagle/module-order';

   // 装载本地业务模块
   moduleRegistry.register(systemModule, ctx);
   moduleRegistry.register(orderModule, ctx);
   ```

### 3. 跨模块协作的唯一合法方式

由于 `tests/architecture-boundary.test.ts` 严格禁止 `modules/order` 导入 `modules/system`，跨模块协作统一使用 `@eagle/core` 提供的两种解耦原语：

1. **事件总线（`eagleEventBus`）**：用于跨模块通知（如订单创建后通知通知中心刷新未读数、触发审计提示等）：

   ```ts
   import { eagleEventBus } from '@eagle/core';

   // 发布事件（order 模块内）
   eagleEventBus.emit('order:created', { orderId: 'ORD-001', amount: 199 });

   // 订阅事件（其他模块或基座布局内，记得在 useEffect cleanup 中取消订阅）
   const off = eagleEventBus.on('order:created', (payload) => {
     console.log('New order:', payload.orderId);
   });
   ```
2. **路由跳转（React Router）**：携带可序列化的 URL 参数跳转，如 `navigate('/system/users?keyword=alice')`。
3. **跨模块公共能力**：若两个模块都需要同一张业务卡片或工具函数，请下沉到 `packages/ui`、`packages/api-sdk` 或 `packages/core`，不要在 `modules/*` 之间互相引用。

### 4. 为模块接入全局 AI Copilot（可选）

在业务页面内通过 `@eagle/ai` 注册只读页面上下文与受控动作：

- `useRegisterAiContext`：仅提供脱敏后的页面摘要（如当前列表筛选条件、汇总统计），禁止暴露密钥与敏感明文。
- `useRegisterAiTool`：声明工具名称、Zod 入参 Schema、所需角色（`roles`）与风险等级（`riskLevel: 'read' | 'write' | 'destructive'`）；写操作和高危操作会自动经由人工确认卡片（Human-in-the-loop）拦截确认。

---

## 三、阶段二：把本地模块平滑拆分为 MF 2.0 远程微应用（实操 SOP）

下面以将 `modules/order` 拆分为独立可部署的 `apps/order-remote`（监听端口 `:3002`）为例，给出完整 6 步实操清单（仓库中已内置 [apps/ops-remote](../apps/ops-remote) 作为完整参考范例）。

### 第 1 步：用脚手架生成远程微应用外壳

```bash
pnpm scaffold:module --name=order-remote --title="订单中心" --mode=remote --port=3002
```

脚手架会自动生成：

- `apps/order-remote/rsbuild.config.ts`：已配置 `@module-federation/rsbuild-plugin`（`name: 'order_remote'`、`exposes: { './module': './src/module.ts' }`、`shared: createEagleMfShared(false)`、`output.assetPrefix: 'auto'`、`server.cors: true`）。
- `apps/order-remote/src/bootstrap.tsx`：独立预览壳（自带 `EagleThemeProvider` + `BrowserRouter` + `@eagle/mocks/browser`，无需启动主基座也能独立开发调试）。
- `apps/order-remote/src/module.ts`：标准 `AppModule` 远程暴露入口。

### 第 2 步：无痛搬迁业务代码（几乎零改动）

1. 将 `modules/order/src/features/`、`src/shared/`、`src/locales.ts` 直接移入 `apps/order-remote/src/`。
2. 更新 `apps/order-remote/src/module.ts`：
   - 将 `source` 设为 `'remote'`；
   - 确保默认导出与命名导出同时保留（兼容 MF 2.0 远程动态加载器）：

     ```ts
     export const orderRemoteModule: AppModule = {
       id: 'order-remote',
       name: '订单中心',
       source: 'remote',
       version: '0.1.0',
       locales: orderLocales,
       menus: [/* 原有菜单 */],
       routes: [/* 原有路由 */],
     };

     export const appModule = orderRemoteModule;
     export default orderRemoteModule;
     ```

3. 核对 `apps/order-remote/package.json` 中的依赖（只保留本模块需要的 `@eagle/*` 与 `catalog:` 依赖），严禁依赖 `apps/shell` 或其他 `apps/*` / `modules/*`。

### 第 3 步：确认 MF 2.0 单例共享一致

所有跨宿主与远程应用共享的运行时库由 [packages/config/src/rsbuild-preset.ts](../packages/config/src/rsbuild-preset.ts) 的 `createEagleMfShared` 统一管理（`react`、`react-dom`、`react-router`、`antd`、`@tanstack/react-query`、`zustand`、`i18next`、`react-i18next`、`@eagle/core`、`@eagle/ui`、`@eagle/ai`、`@eagle/api-sdk` 均为 `singleton: true`）。

> 拆出后不要在远程应用的 `rsbuild.config.ts` 里手写一套独立的 `shared` 配置，始终调用 `createEagleMfShared(false)`，否则容易触发双份 React / 双份 Zustand Store / 双份认证状态问题。

### 第 4 步：从主基座移除静态依赖，切换为运行期远程清单挂载

1. 从 `apps/shell/package.json` 中删除 `@eagle/module-order` 依赖，并删除 `modules/order` 目录与 `bootstrap-modules.ts` 中的静态 `import` 与 `moduleRegistry.register(orderModule, ctx)`。
2. **本地联调接入**：在 [apps/shell/src/modules/bootstrap-modules.ts](../apps/shell/src/modules/bootstrap-modules.ts) 的 `defaultRemotes` 中登记远程描述符（或在运行期配置注入）：

   ```ts
   {
     mfName: 'order_remote',
     entry: import.meta.env.PUBLIC_ORDER_REMOTE_ENTRY ?? 'http://localhost:3002/mf-manifest.json',
     exposedModule: './module',
     displayName: '订单中心 (order_remote)',
   }
   ```

   然后并行启动基座与远程应用验证热插拔：

   ```bash
   PUBLIC_ENABLE_REMOTE_MF=true pnpm exec turbo run dev --parallel --filter=@eagle/shell --filter=@eagle/order-remote
   ```
3. **生产环境零重打包热挂载（核心优势！）**：
   在生产容器中，**无需修改或重新构建 `apps/shell`**，只需在部署主基座时通过环境变量 `EAGLE_REMOTES_JSON` 注入远程清单（容器启动脚本会自动生成 `/env-config.js`）：

   ```bash
   EAGLE_ENABLE_REMOTE_MF=true
   EAGLE_REMOTES_JSON='[
     {"mfName":"ops_remote","entry":"https://cdn.example.com/ops-remote/mf-manifest.json","exposedModule":"./module","displayName":"运维观测中心"},
     {"mfName":"order_remote","entry":"https://cdn.example.com/order-remote/mf-manifest.json","exposedModule":"./module","displayName":"订单中心"}
   ]'
   ```

### 第 5 步：验证容错降级与独立运行

- **远程离线降级**：停掉 `:3002` 后刷新主基座 `:3000`，主基座会在后台 5 秒超时内自动降级并记录告警，绝不阻塞系统管理域等其他模块正常使用。
- **独立预览**：直接运行 `pnpm --filter @eagle/order-remote dev` 并访问 `http://localhost:3002`，确认脱离主基座也可独立开发与调试。
- **生产剔除 Mock Worker**：远程应用的 `rsbuild.config.ts` 已内置 `stripMockWorkerOnBuild` 插件，生产构建会自动清理 `mockServiceWorker.js`。

### 第 6 步：独立部署与架构门禁验收

1. **构建与部署**：
   - `pnpm --filter @eagle/order-remote build` 产出静态目录 `apps/order-remote/dist`（内含 `mf-manifest.json`）。
   - 部署到 Nginx 或 CDN/OSS 时，务必保证：
     - `mf-manifest.json` 设置 `Cache-Control: no-cache, no-store, must-revalidate`（确保主基座第一时间感知新版本）；
     - `static/*` 带内容哈希文件设置 `Cache-Control: public, max-age=31536000, immutable`；
     - 开启面向主基座域名的 CORS 响应头（参考 [deploy/README.md](../deploy/README.md) 与 [deploy/scripts/publish-static.mjs](../deploy/scripts/publish-static.mjs)）。
2. **执行全量架构门禁**：

   ```bash
   pnpm test:arch && pnpm check
   ```

   确认 `apps/shell` 与 `apps/order-remote` 之间零静态依赖、零跨应用导入、MF 共享主版本与 `catalog:` 一致。
