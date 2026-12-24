# 06 · AI 功能交付验收清单（Feature Definition of Done）

凡在 `eagle-cloud-web` 中新增或改造任何业务功能，**必须同时满足以下 8 项方可认定为可上线完成态**，严禁只交「能编译通过的静态页面壳子」：

1. **后端契约零漂移**：先查 `contracts/API_INDEX.md` 与 `contracts/domains/*.md`，DTO 全部从 `@eagle/api-sdk` 生成类型派生；严禁手写后端 DTO、严禁在 `modules/*` 中直接调用裸 `fetch()`、严禁硬编码 5 位业务错误码（必须引用 `EAGLE_ERROR_CODE`）。
2. **标准骨架与视觉 Token**：列表页统一使用 `PageContainer` + `FilterBar` + `EagleTable` + `FormDrawer` + `useTableQueryState`；严禁出现 `bg-white`、`bg-gray-*`、`text-gray-*` 等脱离 `DESIGN.md` 语义 Token 的样式；单页面文件须控制在 `<= 450` 行内，超出即按 FSD Lite 拆分为 `schema.ts` / `api.ts` / `components/`。
3. **四态完整承接**：异步数据区必须完整处理 `Loading`、`Empty`、`Error`（`QueryState` 带重试）与 `Forbidden`（`AuthGuard` / 路由级角色守卫）；提交按钮必须防重复点击（`loading={mutation.isPending}`），失败通过 `formatApiError(err).description` 展示可读错误与 `traceId`。
4. **表单契约校验与幂等**：写表单必须用 `createContractZodRules<TRequest>()` 绑定后端请求 DTO；OpenAPI 标记了 `x-eagle-idempotent` 的写端点必须透传 `idempotencyKey`；写成功后必须精准 `invalidateQueries` 刷新受影响列表。
5. **RBAC 与多租户安全红线**：菜单、路由、操作按钮的 `roles` 必须使用后端 OpenAPI / 平台角色白名单内的合法角色；查询 Key 必须包含 `tenantId` 或依赖 `query-cache-isolation` 清理；严禁在 `localStorage` 持久化 Token，严禁 `dangerouslySetInnerHTML`。
6. **MSW 契约与切片交互测试**：
   - 新增或修改的接口必须在 `packages/mocks` 补充对齐 OpenAPI Schema 的 MSW handler，并在 `tests/openapi-contract.test.ts` 校验 Schema。
   - 新增或改造的业务页面必须在 `tests/slices/<Slice>Page.test.tsx`（`@vitest-environment happy-dom` + `renderWithProviders`）补齐核心交互测试：列表加载/筛选、表单校验失败与成功提交、以及无权角色下的 RBAC 隐藏验证。
7. **国际化与可访问性**：新增菜单、路由标题与关键交互文案补齐 `locales.ts` 中英文词条；图标按钮必须带 `aria-label` 或可读文本。
8. **交付前必跑全量硬门禁**：

   ```bash
   pnpm check && pnpm test:coverage
   ```

   若触及主流程路由、布局或视觉 Token，须额外通过 `pnpm test:e2e`。
