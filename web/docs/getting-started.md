# 新手快速入门指南

本指南帮助你从零开始在 15 分钟内跑通 `eagle-cloud-web`，理解底座核心抽象、标准页面开发方式与日常避坑点。

---

## 一、环境准备与零后端快速体验

### 1. 前置环境

- **Node.js**：`>= 22.22.0`
- **pnpm**：`12.x`（仓库根目录已声明 `packageManager: pnpm@12.30.1`，建议开启 `corepack enable`）

### 2. 一键启动（内置 MSW Mock）

```bash
pnpm install
cp .env.example .env
pnpm dev
```

打开 `http://localhost:3000` 后，无需启动任何 Java 服务即可完整体验：

- **演示登录**：支持切换 `super_admin`（平台超管）、`admin`（租户管理员）、`user`（普通用户）等角色，实时观察菜单、按钮与路由守卫变化。
- **多租户切换**：右上角租户切换器可模拟 `grant_type=tenant_switch` 换票与全站缓存隔离（TanStack Query 自动清空重建）。
- **主题与密度**：支持 `system` / `light` / `dark` 三态主题与默认/紧凑密度切换。
- **UI 组件画廊**：访问 `http://localhost:3000/__dev/ui-gallery` 查看所有 `@eagle/ui` 共享组件的标准用法（仅开发态挂载，生产自动剔除）。
- **AI Copilot**：按 `Cmd/Ctrl + K` 唤起全局 AI 助手，体验流式文本、`@antv/gpt-vis` 嵌入式图表与受控工具的人工确认卡片。

---

## 二、对接真实 `eagle-cloud` 后端联调

1. 启动后端网关（`eagle-gateway-service`，默认 `:8080`）或单体装配服务（`eagle-monolith-service`）。
2. 在 `.env` 中切换为直连真实后端：

   ```env
   PUBLIC_GATEWAY_URL=http://localhost:8080
   PUBLIC_ENABLE_MOCK=false
   ```
3. 运行一键联调诊断脚本，确认网关健康检查、OAuth2 OIDC 元数据与 OpenAPI 端点全部就绪：

   ```bash
   pnpm check:backend
   ```
4. 确认后端 `eagle-auth-service` 中 `eagleWeb` 客户端的 `redirect_uris` 包含 `http://localhost:3000/auth/callback`。
5. 执行 `pnpm dev` 并访问 `http://localhost:3000/login`，即可通过 **OAuth2 PKCE** 或 **短信验证码** 登录真实后端。

---

## 三、底座核心概念（5 分钟掌握）

### 1. 6 大底座包各自做什么？

| 包名               | 职责                                                                                                                                                 | 典型导入示例                                                                                                                                               |
| ------------------ | ---------------------------------------------------------------------------------------------------------------------------------------------------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `@eagle/core`      | 纯底座核心（零 UI 依赖）：`AppModule` 插件协议、运行期配置、OAuth2 PKCE、零包装 `httpClient`、RBAC、STOMP、`i18next`、`eagleEventBus`、`z`（Zod v4） | `import { httpClient, toSpringPageQuery, useAuthStore, eagleEventBus, z } from '@eagle/core';`                                                             |
| `@eagle/ui`        | 全站共享设计系统：AntD v6 + Tailwind v4、CRUD 标准骨架组件、Zod 表单契约锁、错误反馈格式化、`@eagle/ui/chart`（AntV G2 v5）                          | `import { PageContainer, FilterBar, EagleTable, FormDrawer, createContractZodRules } from '@eagle/ui';`<br>`import { EagleChart } from '@eagle/ui/chart';` |
| `@eagle/ai`        | AI 原生底座：多租户隔离会话、页面只读上下文注册、受控 RBAC + 人工确认工具、`EagleCopilotDrawer`                                                      | `import { useRegisterAiContext, useRegisterAiTool } from '@eagle/ai';`                                                                                     |
| `@eagle/api-sdk`   | 平台公共域纯净 SDK：所有 DTO 派生自 OpenAPI 3.1，内置 `systemContractClient` / `authContractClient`、`EAGLE_ERROR_CODE`、`fileApi` 201/202 轮询      | `import { userApi, systemContractClient, EAGLE_ERROR_CODE } from '@eagle/api-sdk';`                                                                        |
| `@eagle/contracts` | 零运行时静态契约包：打包 `auth`/`system` OpenAPI JSON、`.d.ts`、`error-codes` 与 `API_INDEX.md`，供外部仓/派生仓按版本消费                           | `import type { SystemPaths, SystemSchemas } from '@eagle/contracts';`                                                                                      |
| `@eagle/config`    | 共享 `tsconfig`、Rsbuild 网关代理与 MF 2.0 单例共享依赖预设                                                                                          | `import { createEagleGatewayProxy, createEagleMfShared } from '@eagle/config/rsbuild-preset';`                                                             |

> `@eagle/core` 支持子路径导出（`@eagle/core/auth`、`@eagle/core/http`、`@eagle/core/module`、`@eagle/core/realtime`、`@eagle/core/telemetry`），`@eagle/ui/chart` 将 `@antv/g2` 隔离为独立按需 chunk，避免拖慢首屏。

### 2. `AppModule` 插件协议

不管是本地模块（`modules/*`）还是远程微应用（`apps/*-remote`），本质上都只需导出一个标准 `AppModule` 对象，基座就会自动完成路由挂载、侧边栏菜单注入、权限过滤、多语言合并与 AI 工具注册：

```ts
import type { AppModule } from '@eagle/core';
import { lazy } from 'react';

const OrderListPage = lazy(() =>
  import('./features/orders/OrderListPage').then((m) => ({ default: m.OrderListPage })),
);

export const orderModule: AppModule = {
  id: 'order',
  name: '订单中心',
  source: 'local', // 拆为远程 MF 2.0 应用时改为 'remote'
  version: '0.1.0',
  locales: {
    'zh-CN': { 'order.menu.list': '订单列表' },
    'en-US': { 'order.menu.list': 'Orders' },
  },
  menus: [
    {
      key: 'order:list',
      label: 'order.menu.list',
      path: '/orders',
      icon: 'list',
      roles: ['admin', 'operator'],
      order: 30,
    },
  ],
  routes: [
    {
      path: '/orders',
      title: 'order.menu.list',
      element: OrderListPage,
      roles: ['admin', 'operator'],
    },
  ],
};
```

### 3. 写一个标准 CRUD 页面需要哪些组件？

在 `eagle-cloud-web` 中，标准后台管理页遵循统一骨架（详见 [DESIGN.md](../DESIGN.md)）：

1. **`PageContainer`**：页面标题区（仅放主操作按钮，例如「新建」）。
2. **`FilterBar` + `useTableQueryState`**：筛选条件与分页状态自动同步到 URL 查询参数，刷新不丢失。
3. **`EagleTable` + `toSpringPageQuery`**：自动完成 AntD 1-based 页码与后端 Spring Data `Page<T>` 0-based 页码的双向换算。
4. **`FormDrawer` + `createContractZodRules<TRequest>()`**：右侧抽屉表单，吸底固定操作按钮，表单校验字段直接锁死后端请求 DTO。
5. **`AuthGuard` / `StatusBadge` / `QueryState` / `formatApiError`**：统一按钮鉴权、状态标签、加载/空态/重试与结构化错误提示。

---

## 四、新手高频避坑清单（由门禁自动拦截）

| 常见误区                                             | 正确做法                                                                                             | 对应门禁                                  |
| ---------------------------------------------------- | ---------------------------------------------------------------------------------------------------- | ----------------------------------------- |
| 在 `modules/order` 直接 `import` `modules/system`    | 禁止兄弟模块互引；跨模块通信走 `eagleEventBus` 或路由跳转，公共能力下沉至 `packages/*`               | `pnpm test:arch`                          |
| 在 `features/A` 直接引入同模块 `features/B` 内部文件 | 切片隔离；同模块 ≥2 个切片复用的代码提升到本模块 `src/shared/`                                       | `pnpm test:arch`                          |
| 自己手写后端 DTO `interface UserResponse { ... }`    | 严禁手写；从 `@eagle/api-sdk` 或生成类型 `SystemSchemas['UserResponse']` 派生                        | `pnpm typecheck` / `pnpm gen:api --check` |
| 在 `packages/api-sdk` 里写 `if (mockMode)` 分支      | API SDK 必须保持纯净；Mock 统一写在 `packages/mocks`（MSW 网络层拦截）                               | 代码规范 & MSW 契约测试                   |
| 普通用户接口手动传 `X-Tenant-Id` 请求头              | **红线！** 后端会直接 403 (`17002`)；切换租户必须走 `/oauth2/token` (`grant_type=tenant_switch`)     | `httpClient` 内置守卫                     |
| 把 Token 存进 `localStorage` 或 URL 参数             | **红线！** 统一使用 `@eagle/core` 的内存 Token 存储 + 跨标签页广播同步                               | `tests/p0-hardening.test.ts`              |
| 直接引入 `@ant-design/charts` 或硬编码颜色           | 图表统一从 `@eagle/ui/chart` 引入 `<EagleChart>`；颜色使用语义 Token（见 [DESIGN.md](../DESIGN.md)） | `pnpm run lint:antd`                      |
| 在业务代码中直接读 `import.meta.env.PUBLIC_*`        | 统一通过 `getRuntimeConfig()` 读取，保证容器运行期 `env-config.js` 生效                              | `.agents/rules/01-architecture-mf.md`     |

---

## 五、下一步阅读

- 准备开始写新业务模块或拆分远程微前端 → [多模块开发与 MF 2.0 拆分实战指南](multi-module-and-splitting.md)
- 其他后端微服务团队准备接入底座或起新项目 → [基于底座开发其他子系统指南](building-subsystems.md)
- 想高效配合 AI 编写对接后端接口的页面 → [前后端契约治理与 AI 编程指南](api-contracts-and-ai.md)
