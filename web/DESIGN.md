# Eagle Cloud Web · Design System (`DESIGN.md`)

> 本文件是 `eagle-cloud-web` 全站 UI 视觉与页面一致性的**唯一真源**（基于 Ant Design v6.7 + Tailwind CSS v4）。
> 所有页面开发与 AI 辅助生成在编写 JSX / CSS 前，必须严格对齐本规范，并优先通过 `@ant-design/cli`（`antd info / token / semantic`）核验 AntD v6 API。

---

## 1. 设计原则（Visual Identity）

- **克制、高信噪比**：企业云原生中台以信息可读性与操作效率为先，避免营销页式的重渐变、大阴影与多余装饰。
- **单一层级焦点**：画布（`surface`）与卡片面板（`panel`）保持清晰的轻对比边界，禁止在卡片内随意再套多层带边框卡片。
- **全态一致**：每个界面必须原生兼容 **浅色 / 深色 / 跟随系统** 三态与 **舒适（`comfortable`）/ 紧凑（`compact`）** 双密度，且中英文切换不换行错位。
- **数字与状态强语义**：指标数值、表格列、ID 与时间一律等宽对齐（`tabular-nums`）；业务状态统一使用语义徽标 `<StatusBadge>`。

---

## 2. 颜色与语义 Token

所有颜色必须经由 AntD Design Token 或 `packages/ui/src/styles/base.css` 中的 CSS 变量消费，**严禁在业务页面硬编码 `#fff`、`#000`、`bg-white`、`text-emerald-600` 等脱离主题的色值**。

| 语义角色      | Tailwind 类 / CSS 变量                                 | Light 模式 | Dark 模式 | 典型用途                                   |
| :------------ | :----------------------------------------------------- | :--------- | :-------- | :----------------------------------------- |
| 品牌主色      | `eagle-brand` / `--eagle-brand`                        | `#1677ff`  | `#3c89e8` | 主按钮、选中态、主折线图、焦点环           |
| 画布底色      | `bg-eagle-surface` / `--eagle-surface`                 | `#f5f7fa`  | `#0b1017` | 主内容区背景、筛选条嵌套浅底               |
| 面板底色      | `bg-eagle-panel` / `--eagle-panel`                     | `#ffffff`  | `#141b24` | 侧边栏、顶栏、Card、Table 容器、PageHeader |
| 次级面板      | `bg-eagle-subtle` / `--eagle-subtle`                   | `#f8fafc`  | `#1a2330` | 表头、统计卡图标底、代码/JSON 预览块       |
| 常规边框      | `border-eagle-border` / `--eagle-border`               | `#e4e9f2`  | `#253244` | 卡片描边、顶栏/侧边栏分割线                |
| 弱分割线      | `border-eagle-border-subtle` / `--eagle-border-subtle` | `#eef2f7`  | `#1e2938` | 卡片内部分区、表单分组分割线               |
| 主文字        | `text-eagle-text` / `--eagle-text`                     | `#172030`  | `#eef2f8` | 页面标题、表格主字段、KPI 大数字           |
| 次要文字      | `text-eagle-muted` / `--eagle-muted`                   | `#64748b`  | `#94a3b8` | 副标题、辅助说明、次级列                   |
| 成功 / 正向   | `text-eagle-success` / `--eagle-success`               | `#16a34a`  | `#4ade80` | 在线、启用、正向环比增长                   |
| 警告 / 待处理 | `text-eagle-warning` / `--eagle-warning`               | `#d97706`  | `#fbbf24` | 告警、待人工确认、Mock 标识                |
| 危险 / 异常   | `text-eagle-danger` / `--eagle-danger`                 | `#dc2626`  | `#f87171` | 冻结、失败、删除、负向告警                 |
| 信息 / 处理中 | `text-eagle-info` / `--eagle-info`                     | `#1677ff`  | `#60a5fa` | 进行中、运行态提示                         |

---

## 3. 排版与间距阶梯

### 3.1 字体栈

- **UI 无衬线**：`-apple-system, BlinkMacSystemFont, 'Inter', 'PingFang SC', 'Hiragino Sans GB', 'Microsoft YaHei', 'Segoe UI', Roboto, sans-serif`
- **等宽代码/ID**：`'JetBrains Mono', 'SFMono-Regular', ui-monospace, Menlo, Consolas, monospace`
- **数值对齐**：KPI 大字、百分比、时间戳、金额、编号必须加 `tabular-nums`（AntD `Table`、`Statistic` 已在 `base.css` 全局开启 `font-variant-numeric: tabular-nums`）。

### 3.2 字号层级

| 层级           | 字号 / 行高 / 字重  | 使用场景                         |
| :------------- | :------------------ | :------------------------------- |
| Page Title     | `18px / 26px / 600` | `PageContainer` 主标题           |
| KPI Value      | `26px / 32px / 600` | `StatCard` 核心指标数值          |
| Section Title  | `15px / 22px / 600` | Card 标题、Drawer 标题、分组标题 |
| Body Default   | `14px / 22px / 400` | 表格正文、表单项、按钮文字       |
| Caption / Meta | `12px / 18px / 400` | 副标题、辅助提示、次要元数据     |

### 3.3 间距与圆角基准（4px 网格）

- **页面外边距**：`20px`（`p-5`），紧凑模式下收窄为 `16px`。
- **区块垂直间距**：`16px`（`gap-4`）。
- **网格列间距**：`16px`（`gap-4` / `gutter={[16, 16]}`）。
- **按钮/控件水平间距**：`8px`（`gap-2`）。
- **圆角**：按钮/输入框 `8px`（`borderRadius: 8`）；卡片/面板/抽屉区块 `12px`（`borderRadiusLG: 12`）；Tag/Badge `6px`。

---

## 4. 四类标准中台页面骨架（Page Archetypes）

新增业务页面时，**必须从以下 4 种骨架中选择最匹配的一种**，避免每个页面自行发明布局结构：

### 骨架 A：概览仪表盘（Dashboard）

```text
PageContainer (标题 + 副标题 + 刷新按钮)
 ├── QueryState → CSS Grid 4 列等高 <StatCard /> (xs:1 sm:2 lg:4)
 └── 双栏分析区 (14 / 10 或 12 / 12) → <Card> + <EagleChart />
```

### 骨架 B：标准 CRUD 列表页（Management List）

```text
PageContainer (标题 + 副标题 + 唯一主操作按钮如「新建」)
 ├── <FilterBar /> (独立筛选卡片：搜索框 / 下拉 / 日期 + 查询 / 重置)
 ├── 数据面板 Card：
 │    ├── 顶部轻量工具栏 (总条数 / 快捷状态提示 + 刷新按钮)
 │    └── <EagleTable /> (自动换算 0-based / 1-based 分页，URL 查询态走 useTableQueryState)
 └── <FormDrawer /> (右侧抽屉表单：sm 440 / md 560 / lg 720，固定吸底取消/提交按钮)
```

### 骨架 C：详情与配置页（Detail / Settings）

```text
PageContainer (标题 + 返回/操作按钮)
 └── 纵向 <Card> 分组（每组清晰标题 + Descriptions 或 2 列 Form，底部固定保存条）
```

### 骨架 D：抽屉/弹窗交互（Overlay）

- **新建/编辑字段 ≥ 3 个或含多选/复杂联动**：统一使用 `<FormDrawer>`（`size="sm" | "md" | "lg"`），保持列表上下文可见。
- **轻量单步确认/简短分配（≤ 2 个字段）**：可使用 `<Modal>`，危险操作统一配 `<Popconfirm>`。

---

## 5. 硬性视觉与代码禁令（Do & Don't）

| 规则项           | 推荐（Do）                                                                | 禁止（Don't）                                                                              |
| :--------------- | :------------------------------------------------------------------------ | :----------------------------------------------------------------------------------------- |
| **主按钮唯一性** | 单个页面/抽屉最多 **1 个** `type="primary"`                               | 顶栏同时并排 2~3 个蓝色主按钮                                                              |
| **筛选栏归位**   | 检索条件统一放 `<FilterBar>`，支持回车查询与一键重置                      | 把搜索框、下拉框塞进 `PageContainer.extra`                                                 |
| **状态可视化**   | 统一使用 `<StatusBadge tone="success\|warning\|danger\|info\|neutral" />` | 各页面混用裸 `Tag`、裸 `Badge` 与硬编码 Tailwind 颜色                                      |
| **异步兜底**     | 区块首屏统一用 `<QueryState>` 承接骨架屏、错误回退（含 `traceId`）与空态  | 只判断 `isLoading`，忽略 `isError` 或裸露白屏                                              |
| **AntD v6 API**  | 写代码前先用 `antd info/token/semantic` 查证，改完跑 `pnpm run lint:antd` | 使用已废弃属性（如 `Spin tip`、`Alert onClose`、`Drawer destroyOnClose`、`Modal visible`） |
| **URL 筛选同步** | 列表分页/搜索词使用 `useTableQueryState` 同步 URL SearchParams            | 全部放 `useState` 导致刷新丢页码和条件                                                     |

---

## 6. AI 生成与验收闭环

1. **生成前**：阅读本文件与 `.agents/rules/03-ui-tailwind-antd.md`，优先复用 `@eagle/ui` 模式组件（`PageContainer`、`FilterBar`、`FormDrawer`、`StatCard`、`StatusBadge`、`QueryState`、`RowActions`、`CopyableText`、`EagleTable`、`EagleChart`、`EagleUpload`）及展示格式化工具（`formatBytes`、`maskPhone`、`formatPercent`）。
2. **组件沙盒预览**：本地运行 `pnpm dev` 后访问 `/__dev/ui-gallery`（仅开发态挂载，生产自动剔除），可一站式预览全部语义 Token 与组件在浅色 / 深色 / 紧凑密度 / 双语及各类异步状态下的渲染效果。
3. **生成后**：运行 `pnpm run lint:antd && pnpm check`。
4. **视觉验收**：启动 `pnpm dev`，使用浏览器分别核验 **1440px 浅色模式** 与 **深色模式**（必要时检查紧凑密度）下的对齐、截断、对比度与滚动条表现。
