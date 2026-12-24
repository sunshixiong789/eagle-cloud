# 基于底座开发其他子系统指南（跨后端服务与多团队协作）

当其他业务团队基于 `eagle-cloud` 后端开发新的业务微服务（例如 `eagle-order-service`、`eagle-crm-service`、`eagle-billing-service`）时，前端团队有 **3 种标准接入模式** 可以复用本底座的能力，避免重复造认证、多租户、布局、视觉体系、AI 助手与契约工具轮子。

---

## 一、三种子系统接入模式对比与选型

```mermaid
flowchart LR
  Base["eagle-cloud-web 底座<br/>(@eagle/core, ui, ai, api-sdk, contracts, config)"]
  Base -->|"模式 A：独立仓 MF 2.0 远程应用"| A["挂入统一中台基座 (apps/shell)<br/>同域名、同导航、独立仓库发版"]
  Base -->|"模式 B：pnpm export:template 派生整仓"| B["独立中台站 (如 nova-web)<br/>独立域名、独立品牌、自带完整壳与系统域"]
  Base -->|"模式 C：私服 npm 按需引入 @eagle/*"| C["已有独立前端项目<br/>仅复用认证/HTTP/UI/契约包"]
```

| 接入模式                                          | 适用场景                                                                                                                                        | 推荐依赖方式                                                                                                         | 部署形态                                                                                    |
| ------------------------------------------------- | ----------------------------------------------------------------------------------------------------------------------------------------------- | -------------------------------------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------- |
| **模式 A：独立仓库 MF 2.0 远程微应用**            | 业务子系统仍属于同一个统一企业中台（共享同一套顶栏、菜单、登录态、租户切换与 AI Copilot），但由不同业务团队在独立 Git 仓库自治开发              | 消费私服 npm `@eagle/*` 包（与基座保持相同主版本）                                                                   | 独立打包上传 CDN/Nginx，产出 `mf-manifest.json`，通过主基座 `EAGLE_REMOTES_JSON` 动态热挂载 |
| **模式 B：派生独立前端项目（`export:template`）** | 需要独立域名、独立品牌/标题与独立中台壳的垂直业务平台（如 SaaS 子产品 `easy-mind-web`、`nova-web`），镜像后端 `./gradlew exportProjectTemplate` | `--consume=registry`（推荐：消费私服 npm，后续升版本同步底座演进）或 `--consume=workspace`（源码全量带走，深度定制） | 独立部署整套前端应用                                                                        |
| **模式 C：轻量级接入私服包**                      | 已有存量 React 19 前端应用，只想接入统一认证、多租户 HTTP 客户端、AntD v6 主题或后端契约类型                                                    | 直接 `pnpm add @eagle/core @eagle/ui @eagle/contracts`                                                               | 保持原项目部署方式                                                                          |

---

## 二、前置准备：发布底座 `@eagle/*` 包到团队私服 npm

模式 A / B（`registry`）/ C 的前提是将底座的 6 个可发布包发布至团队私有 npm Registry（Verdaccio / Nexus / GitLab Package Registry / GitHub Packages）：

| 包名               | 说明                                                                       |
| ------------------ | -------------------------------------------------------------------------- |
| `@eagle/core`      | 认证、HTTP、RBAC、模块注册、STOMP、i18n、EventBus、Telemetry               |
| `@eagle/ui`        | 全站设计系统组件、AntV G2 图表 (`@eagle/ui/chart`)、Zod 表单契约锁         |
| `@eagle/ai`        | AI Copilot 抽屉、多租户会话隔离、上下文与受控工具协议                      |
| `@eagle/api-sdk`   | 平台公共域（auth/system）SDK、强类型 OpenAPI 客户端与 `EAGLE_ERROR_CODE`   |
| `@eagle/contracts` | 零运行时静态契约包（OpenAPI 3.1 JSON + `.d.ts` + 错误码 + `API_INDEX.md`） |
| `@eagle/config`    | 共享 `tsconfig`、Rsbuild 网关代理与 MF 2.0 单例预设                        |

> 注意：`@eagle/mocks` 标记为 `"private": true`，仅用于本仓测试与演示，**不会**被发布到私服 npm。

### 发布步骤（使用 Changesets + Rslib）

```bash
# 1. 全量验证并构建 6 个底座包（输出 ESM + .d.ts）
pnpm check && pnpm build:packages

# 2. 记录变更日志与语义化版本号
pnpm changeset
pnpm exec changeset version

# 3. 构建并发布到 .npmrc 配置的私有 Registry
pnpm release:packages
```

---

## 三、模式 A 实战：其他后端服务开发独立仓 MF 2.0 子系统并挂载到统一中台

假设后端团队通过 `eagle-cloud` 的 `./gradlew scaffoldService --name=order --port=8083` 创建了订单微服务，并在网关 `eagle-gateway-service` 注册了路由 `Path=/order/**`（`StripPrefix=1`）。前端订单团队在独立仓库 `eagle-order-web` 中接入中台的完整步骤如下：

### 1. 初始化独立远程微应用仓库

参考 [apps/ops-remote](../apps/ops-remote) 或先在底座运行脚手架生成样板后拷出至独立仓库：

```bash
# 在独立仓库中安装私服底座包（版本号与主基座保持主版本一致）
pnpm add @eagle/core @eagle/ui @eagle/ai @eagle/api-sdk @eagle/contracts react react-dom react-router antd @tanstack/react-query zustand i18next react-i18next
pnpm add -D @eagle/config @rsbuild/core @rsbuild/plugin-react @module-federation/rsbuild-plugin openapi-typescript typescript
```

### 2. 配置 `rsbuild.config.ts`（暴露标准 `./module`）

```ts
import { createEagleGatewayProxy, createEagleMfShared } from '@eagle/config/rsbuild-preset';
import { pluginModuleFederation } from '@module-federation/rsbuild-plugin';
import { defineConfig } from '@rsbuild/core';
import { pluginReact } from '@rsbuild/plugin-react';

export default defineConfig({
  plugins: [
    pluginReact(),
    pluginModuleFederation({
      name: 'order_remote', // 全局唯一 snake_case 标识，须与主基座 remotes.mfName 一致
      exposes: {
        './module': './src/module.ts',
      },
      shared: createEagleMfShared(false),
      dts: true,
    }),
  ],
  server: {
    port: 3002,
    cors: true,
    proxy: {
      ...createEagleGatewayProxy(),
      // 追加本业务微服务的网关代理前缀（与网关 Path=/order/** 对齐）
      '/order': {
        target: process.env.PUBLIC_GATEWAY_URL || 'http://localhost:8080',
        changeOrigin: true,
      },
    },
  },
  output: {
    assetPrefix: 'auto',
  },
});
```

### 3. 接入自有后端微服务的 OpenAPI 契约

在子系统仓库中，复用 `@eagle/api-sdk` 提供的 `createContractClient` 工厂函数，直接基于新微服务的 OpenAPI 3.1 快照生成强类型客户端——**天然继承统一 Token 刷新、多租户安全红线、W3C `traceparent` 与 `Accept-Language`**：

```bash
# 1. 从订单服务的离线 OpenAPI 快照（或网关 /v3/api-docs/order）生成类型
pnpm exec openapi-typescript ./contracts/order.openapi.json -o ./src/generated/order.d.ts
```

```ts
// src/api/order-client.ts
import { createContractClient } from '@eagle/api-sdk';
import type { components, paths as OrderPaths } from '../generated/order';

export type OrderResponse = components['schemas']['OrderResponse'];
export type CreateOrderRequest = components['schemas']['CreateOrderRequest'];

// 自动附加网关前缀 /order，编译期校验路径、参数、请求体与响应类型
export const orderContractClient = createContractClient<OrderPaths>({
  basePath: '/order',
});

export const orderApi = {
  getDetail(orderId: number, signal?: AbortSignal) {
    return orderContractClient.get('/api/v1/orders/{orderId}', {
      path: { orderId },
      signal,
    });
  },
  create(payload: CreateOrderRequest) {
    return orderContractClient.post('/api/v1/orders', {
      body: payload,
      idempotencyKey: true, // 自动附加合规 Idempotency-Key
    });
  },
};
```

### 4. 导出标准 `AppModule` 并挂入统一中台基座

1. 在 `src/module.ts` 中导出标准 `AppModule`（`source: 'remote'`，声明路由、菜单、权限角色与多语言词条）。
2. 发布构建产物（`dist/`）到静态站点或 CDN（确保 `mf-manifest.json` 禁用缓存并允许主基座域名 CORS）。
3. 在统一中台主基座的部署配置中将 `order_remote` 加入 `EAGLE_REMOTES_JSON`，**无需改动主基座一行代码**，刷新中台即可看到「订单中心」菜单并共享登录态与当前租户！

---

## 四、模式 B 实战：派生完全独立的子系统前端仓库（`export:template`）

当你的业务系统需要**独立域名、独立品牌与独立前端主基座**（镜像后端 `eagle-cloud` 的 `./gradlew exportProjectTemplate`）时，使用整仓模板导出器：

### 1. 推荐：私服依赖模式（`--consume=registry`）

下游仓不包含 `packages/{core,ui,ai,api-sdk,contracts,config}` 源码，而是像普通第三方库一样从私服 npm 消费 `@eagle/*`，后续底座修复安全漏洞或升级组件时，下游仓只需升级 `@eagle/*` 版本号即可无痛跟进：

```bash
pnpm export:template \
  --name=nova-web \
  --title="Nova 业务中台" \
  --target=../../nova-web \
  --consume=registry \
  --eagle-version=^0.1.0
```

### 2. 源码全量模式（`--consume=workspace`）

当团队暂无私有 npm Registry 或需要对底座本身做深度魔改时，可将 `packages/*` 一并导出到新仓库：

```bash
pnpm export:template \
  --name=nova-web \
  --title="Nova 业务中台" \
  --target=../../nova-web \
  --consume=workspace
```

### 3. 导出后的新仓库初始化步骤

```bash
cd ../../nova-web
pnpm install
cp .env.example .env

# 1. 创建你自己的业务模块（例如订单域）
pnpm scaffold:module --name=order --title="订单中心"

# 2. 如果后端同样是由 eagle-cloud 派生的新仓库，同步其离线 OpenAPI 契约
pnpm gen:api --from-backend=../nova-cloud/docs/contracts/openapi

# 3. 跑通全量验收门禁
pnpm check
```

### 4. 导出后务必检查的 4 项配置

1. **OAuth2 客户端与回调地址**：在对应后端的 `eagle-auth-service` 中配置独立子系统的 `client_id`（或复用 `eagleWeb`）并将新域名回调地址加入 `redirect_uris` 与 `post_logout_redirect_uris`。
2. **网关代理与 Nginx 反代**：在 `packages/config`（或新仓的 `rsbuild.config.ts`）以及 `deploy/docker/nginx.conf.template` 中增加新后端服务前缀（如 `/order/**`）的转发规则。
3. **品牌与视觉微调**：通过 `EagleThemeProvider` 与 [DESIGN.md](../DESIGN.md) 的语义 Token 调整品牌主色，不破坏浅/深色与 AntD v6 层隔离。
4. **移除不需要的示例模块**：若独立子系统不需要 `ops-remote` 运维监控示例，可直接从 `remotes` 默认列表与 `apps/` 中移除。

---

## 五、前后端跨团队联调契约清单

无论采用模式 A、B 还是 C，新后端服务接入前端底座时请按以下清单对齐，可省去 90% 联调扯皮：

| 检查项           | 后端要求（`eagle-cloud`）                                                          | 前端对接方式（`eagle-cloud-web`）                                        |
| ---------------- | ---------------------------------------------------------------------------------- | ------------------------------------------------------------------------ |
| **响应结构**     | 2xx 直接返回业务 JSON（无 `ApiResult` 包装），204 无响应体                         | 直接使用 `httpClient` / `createContractClient`                           |
| **分页格式**     | Spring Data `Page<T>` / `StablePage<T>`（`page` 从 0 开始）                        | `<EagleTable>` + `toSpringPageQuery` 自动换算                            |
| **网关路径**     | 在网关配置 `Path=/<svc>/**` + `StripPrefix=1` + `OpenApiProxyController`           | `createContractClient<SvcPaths>({ basePath: '/<svc>' })`                 |
| **认证与多租户** | 接入 `eagle-resource-server-starter`；切租户走 `grant_type=tenant_switch`          | 自动携带 Bearer JWT；普通用户严禁注入 `X-Tenant-Id`                      |
| **错误码契约**   | 错误码枚举实现 `ErrorCode`（业务域取号 `50000–89999`），接入离线导出               | `pnpm gen:api` 生成 `EAGLE_ERROR_CODE` + `formatApiError` 统一展示       |
| **离线 OpenAPI** | 引入 `eagle-openapi-starter`，配置离线导出任务与 `OpenApiContractSnapshotTest`     | 离线生成 `.d.ts` + 低 Token `API_INDEX.md` + MSW OpenAPI 3.1 Schema 校验 |
| **文件上传**     | 复用系统域 `/system/api/files`（或遵循 `201/202 + Retry-After + Idempotency-Key`） | 直接复用 `<EagleUpload>` 与 `fileApi.uploadAndAwaitPublish`              |
