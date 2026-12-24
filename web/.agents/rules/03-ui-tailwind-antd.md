# 03 · UI、样式、图表与表单规范

- **视觉契约真源**：编写或修改任何页面 UI 前必须先阅读前端工程根目录 [DESIGN.md](../../DESIGN.md)<!-- monorepo-only:start -->（全栈仓库即 `web/DESIGN.md`）<!-- monorepo-only:end -->，并使用 `@ant-design/cli`（`antd info / token / semantic`）核验 Ant Design v6 API，修改后执行 `pnpm run lint:antd` 确保零废弃用法。
- **样式隔离**：Ant Design v6 必须包裹在 `<StyleProvider layer>` 中；全站 CSS 保持 `@layer theme, base, antd, components, utilities;` 顺序，避免 Tailwind v4 与 AntD 样式优先级冲突。
- **暗黑模式、密度与多语言**：
  - 主题必须兼容三态（`system` / `light` / `dark`）与双密度（`comfortable` / `compact`），颜色优先使用 `DESIGN.md` 定义的语义化 CSS 变量（`eagle-surface` / `eagle-panel` / `eagle-subtle` / `eagle-border` / `eagle-text` / `eagle-muted` / `eagle-success` / `eagle-warning` / `eagle-danger`）或 AntD Token，严禁硬编码纯白/纯黑或裸色值（如 `bg-white`、`text-emerald-600`）。
  - 文案通过 `useLocaleStore` / `i18next` 注册与读取，支持插值参数（如 `{{name}}`）。
- **中台模式组件优先**：
  - 列表页统一组合 `PageContainer` + `FilterBar` + `EagleTable` + `FormDrawer` + `StatusBadge` + `useTableQueryState`；筛选条件禁止塞进 `PageContainer.extra`。
  - 仪表盘指标卡统一使用 `StatCard`，异步区块统一使用 `QueryState` 承接加载骨架屏、错误（含 `formatApiError` + `traceId` + 重试）与空态。
- **图表选型（AntV 双底层）**：
  - 常规页面与仪表盘图表统一使用 `@eagle/ui/chart` 的 `<EagleChart>`（底层为框架无关的 `@antv/g2` v5，自动联动暗黑主题 `classic` / `classicDark`）；**禁止**直接引入 `@ant-design/charts` 或 `@ant-design/plots` 以避免 React 19 兼容风险。
  - AI 对话流式图表统一走 `@eagle/ai` 内置的 `@antv/gpt-vis` 渲染器。
- **表单校验**：默认使用 AntD v6 `Form` 配合 `@eagle/ui` 的 `createZodRule` / `createZodFieldRules` 复用 Zod v4 Schema。
- **异常兜底**：页面或复杂区块必须包裹 `PageErrorBoundary` 或 `RemoteErrorBoundary`，API 错误通过 `formatApiError` 展示友好提示与可复制的 `traceId`。
