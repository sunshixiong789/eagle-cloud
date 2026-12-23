import {
  CloudServerOutlined,
  CopyOutlined,
  DeleteOutlined,
  EditOutlined,
  EyeOutlined,
  PlusOutlined,
  ReloadOutlined,
  SafetyCertificateOutlined,
  SearchOutlined,
  TeamOutlined,
  ThunderboltOutlined,
} from '@ant-design/icons';
import {
  EagleApiError,
  type SpringPage,
  type ThemeDensity,
  type ThemePreference,
  useLocaleStore,
  useThemeStore,
  z,
} from '@eagle/core';
import {
  CopyableText,
  createZodFieldRules,
  EagleTable,
  EagleUpload,
  FilterBar,
  FormDrawer,
  type FormDrawerSize,
  formatBytes,
  formatPercent,
  maskPhone,
  PageContainer,
  QueryState,
  RowActions,
  StatCard,
  StatusBadge,
  type StatusTone,
  useTableQueryState,
} from '@eagle/ui';
import { EagleChart } from '@eagle/ui/chart';
import {
  App as AntdApp,
  Button,
  Card,
  Form,
  Input,
  Segmented,
  Select,
  Space,
  Switch,
  Tag,
  Typography,
} from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { useMemo, useState } from 'react';

interface TokenSwatch {
  name: string;
  cssVar: string;
  twClass: string;
  swatchClass: string;
  usage: string;
}

const TOKEN_SWATCHES: TokenSwatch[] = [
  {
    name: '品牌主色',
    cssVar: '--eagle-brand',
    twClass: 'bg-eagle-brand',
    swatchClass: 'bg-eagle-brand',
    usage: '主按钮 / 选中态 / 主折线',
  },
  {
    name: '画布底色',
    cssVar: '--eagle-surface',
    twClass: 'bg-eagle-surface',
    swatchClass: 'bg-eagle-surface',
    usage: '主内容区背景',
  },
  {
    name: '面板底色',
    cssVar: '--eagle-panel',
    twClass: 'bg-eagle-panel',
    swatchClass: 'bg-eagle-panel',
    usage: 'Card / Table / 页头容器',
  },
  {
    name: '次级面板',
    cssVar: '--eagle-subtle',
    twClass: 'bg-eagle-subtle',
    swatchClass: 'bg-eagle-subtle',
    usage: '表头 / 代码胶囊 / 图标底',
  },
  {
    name: '常规边框',
    cssVar: '--eagle-border',
    twClass: 'border-eagle-border',
    swatchClass: 'bg-eagle-border',
    usage: '卡片描边 / 区域分割',
  },
  {
    name: '主文字',
    cssVar: '--eagle-text',
    twClass: 'text-eagle-text',
    swatchClass: 'bg-eagle-text',
    usage: '标题 / 正文 / KPI 数值',
  },
  {
    name: '次要文字',
    cssVar: '--eagle-muted',
    twClass: 'text-eagle-muted',
    swatchClass: 'bg-eagle-muted',
    usage: '副标题 / 辅助元数据',
  },
  {
    name: '成功语义',
    cssVar: '--eagle-success',
    twClass: 'text-eagle-success',
    swatchClass: 'bg-eagle-success',
    usage: '在线 / 启用 / 正向增长',
  },
  {
    name: '警告语义',
    cssVar: '--eagle-warning',
    twClass: 'text-eagle-warning',
    swatchClass: 'bg-eagle-warning',
    usage: '告警 / 待确认 / 配额提醒',
  },
  {
    name: '危险语义',
    cssVar: '--eagle-danger',
    twClass: 'text-eagle-danger',
    swatchClass: 'bg-eagle-danger',
    usage: '冻结 / 失败 / 删除操作',
  },
  {
    name: '信息语义',
    cssVar: '--eagle-info',
    twClass: 'text-eagle-info',
    swatchClass: 'bg-eagle-info',
    usage: '运行中 / 提示标签',
  },
];

interface DemoRecord {
  id: number;
  code: string;
  name: string;
  owner: string;
  phone: string;
  status: 'RUNNING' | 'PAUSED' | 'ERROR';
  memoryBytes: number;
  uptimeRatio: number;
  updatedAt: string;
}

const DEMO_RECORDS: DemoRecord[] = [
  {
    id: 1001,
    code: 'svc-gateway-prod',
    name: 'API 网关集群',
    owner: '张伟',
    phone: '13800138001',
    status: 'RUNNING',
    memoryBytes: 1024 * 1024 * 786,
    uptimeRatio: 0.9994,
    updatedAt: '2026-12-22 23:40:12',
  },
  {
    id: 1002,
    code: 'svc-auth-oauth2',
    name: '统一认证中心',
    owner: '李娜',
    phone: '13911223344',
    status: 'RUNNING',
    memoryBytes: 1024 * 1024 * 512,
    uptimeRatio: 0.9982,
    updatedAt: '2026-12-22 23:35:08',
  },
  {
    id: 1003,
    code: 'svc-billing-worker',
    name: '异步计费任务节点',
    owner: '王强',
    phone: '13766554433',
    status: 'PAUSED',
    memoryBytes: 1024 * 1024 * 256,
    uptimeRatio: 0.961,
    updatedAt: '2026-12-22 22:18:45',
  },
  {
    id: 1004,
    code: 'svc-audit-sink',
    name: '审计日志归档管道',
    owner: '赵敏',
    phone: '13699887766',
    status: 'ERROR',
    memoryBytes: 1024 * 1024 * 1480,
    uptimeRatio: 0.874,
    updatedAt: '2026-12-22 21:05:30',
  },
];

const DEMO_FORM_RULES = createZodFieldRules({
  name: z.string().min(2, '名称至少 2 个字符').max(64),
  code: z
    .string()
    .min(2, '编码至少 2 个字符')
    .regex(/^[a-z0-9-]+$/, '仅支持小写字母、数字和连字符'),
  email: z
    .string()
    .optional()
    .refine((v) => !v || /^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(v), '请输入有效邮箱'),
});

const GALLERY_DEFAULT_FILTERS = { keyword: '', status: '' };

const STATUS_BADGE_TONES: Array<{ tone: StatusTone; label: string; pulse?: boolean }> = [
  { tone: 'success', label: '运行中', pulse: true },
  { tone: 'info', label: '同步中' },
  { tone: 'warning', label: '待人工确认' },
  { tone: 'danger', label: '已冻结' },
  { tone: 'neutral', label: '已归档' },
];

export function DevUiGalleryPage() {
  const { message } = AntdApp.useApp();

  const themePref = useThemeStore((s) => s.preference);
  const density = useThemeStore((s) => s.density);
  const setThemePref = useThemeStore((s) => s.setPreference);
  const setDensity = useThemeStore((s) => s.setDensity);
  const locale = useLocaleStore((s) => s.locale);
  const setLocale = useLocaleStore((s) => s.setLocale);

  const [statLoading, setStatLoading] = useState(false);
  const [queryMode, setQueryMode] = useState<'ready' | 'loading' | 'error' | 'empty'>('ready');
  const [uploadSimulate202, setUploadSimulate202] = useState(false);

  const [drawerSize, setDrawerSize] = useState<FormDrawerSize>('md');
  const [drawerOpen, setDrawerOpen] = useState(false);
  const [drawerSubmitting, setDrawerSubmitting] = useState(false);
  const [demoForm] = Form.useForm<{ name: string; code: string; email?: string }>();

  const tableState = useTableQueryState({
    defaultFilters: GALLERY_DEFAULT_FILTERS,
    paramPrefix: 'gal_',
  });
  const [keywordInput, setKeywordInput] = useState(tableState.filters.keyword ?? '');

  const filteredRecords = useMemo(() => {
    const kw = (tableState.filters.keyword ?? '').toLowerCase();
    const st = tableState.filters.status ?? '';
    return DEMO_RECORDS.filter((item) => {
      const matchKw =
        !kw ||
        item.name.toLowerCase().includes(kw) ||
        item.code.toLowerCase().includes(kw) ||
        item.owner.toLowerCase().includes(kw);
      const matchStatus = !st || item.status === st;
      return matchKw && matchStatus;
    });
  }, [tableState.filters.keyword, tableState.filters.status]);

  const demoPageData = useMemo<SpringPage<DemoRecord>>(() => {
    const start = (tableState.page - 1) * tableState.pageSize;
    const content = filteredRecords.slice(start, start + tableState.pageSize);
    return {
      content,
      totalElements: filteredRecords.length,
      totalPages: Math.max(1, Math.ceil(filteredRecords.length / tableState.pageSize)),
      size: tableState.pageSize,
      number: tableState.page - 1,
      first: tableState.page === 1,
      last: start + tableState.pageSize >= filteredRecords.length,
      empty: content.length === 0,
    };
  }, [filteredRecords, tableState.page, tableState.pageSize]);

  const demoError = useMemo(
    () =>
      new EagleApiError('租户存储空间已达配额上限', {
        status: 409,
        errorCode: 40011,
        traceId: '9f8e7d6c5b4a32109f8e7d6c5b4a3210',
      }),
    [],
  );

  const latencyChartSpec = useMemo(
    () => ({
      type: 'view' as const,
      data: [
        { day: '周一', p95: 42 },
        { day: '周二', p95: 38 },
        { day: '周三', p95: 51 },
        { day: '周四', p95: 36 },
        { day: '周五', p95: 44 },
        { day: '周六', p95: 29 },
        { day: '周日', p95: 33 },
      ],
      encode: { x: 'day', y: 'p95' },
      scale: { y: { nice: true } },
      axis: { x: { title: false }, y: { title: 'P95 延迟 (ms)' } },
      children: [
        { type: 'area' as const, style: { fillOpacity: 0.16, fill: '#1677ff' } },
        { type: 'line' as const, style: { stroke: '#1677ff', lineWidth: 2 } },
        { type: 'point' as const, style: { fill: '#1677ff', r: 3 } },
      ],
    }),
    [],
  );

  const columns: ColumnsType<DemoRecord> = [
    {
      title: '服务名称 / 标识',
      key: 'name',
      render: (_, row) => (
        <div className="flex flex-col gap-1">
          <Typography.Text strong>{row.name}</Typography.Text>
          <div>
            <CopyableText value={row.code} copiedMessage={`已复制服务标识 ${row.code}`} />
          </div>
        </div>
      ),
    },
    {
      title: '负责人 / 脱敏手机',
      key: 'owner',
      render: (_, row) => (
        <div className="flex flex-col text-xs">
          <span className="text-eagle-text">{row.owner}</span>
          <span className="eagle-tabular-nums text-eagle-muted">{maskPhone(row.phone)}</span>
        </div>
      ),
    },
    {
      title: '状态',
      dataIndex: 'status',
      width: 120,
      render: (status: DemoRecord['status']) => (
        <StatusBadge
          tone={status === 'RUNNING' ? 'success' : status === 'PAUSED' ? 'warning' : 'danger'}
          label={status === 'RUNNING' ? '运行中' : status === 'PAUSED' ? '已暂停' : '异常'}
          pulse={status === 'RUNNING'}
        />
      ),
    },
    {
      title: '内存占用',
      dataIndex: 'memoryBytes',
      width: 112,
      render: (bytes: number) => (
        <Tag className="eagle-tabular-nums m-0">{formatBytes(bytes, 1)}</Tag>
      ),
    },
    {
      title: '可用率',
      dataIndex: 'uptimeRatio',
      width: 96,
      render: (ratio: number) => (
        <span className="eagle-tabular-nums font-medium text-eagle-text">
          {formatPercent(ratio, 2)}
        </span>
      ),
    },
    {
      title: '最近更新',
      dataIndex: 'updatedAt',
      width: 168,
      render: (val: string) => (
        <span className="eagle-tabular-nums text-xs text-eagle-muted">{val}</span>
      ),
    },
    {
      title: '操作',
      key: 'actions',
      width: 184,
      fixed: 'end',
      render: (_, row) => (
        <RowActions
          maxVisible={2}
          items={[
            {
              key: 'view',
              label: '查看',
              icon: <EyeOutlined />,
              onClick: () => void message.info(`查看服务「${row.name}」`),
            },
            {
              key: 'edit',
              label: '编辑',
              icon: <EditOutlined />,
              onClick: () => {
                demoForm.setFieldsValue({ name: row.name, code: row.code });
                setDrawerSize('md');
                setDrawerOpen(true);
              },
            },
            {
              key: 'clone',
              label: '复制配置',
              icon: <CopyOutlined />,
              onClick: () => void message.success(`已复制「${row.code}」配置模板`),
            },
            {
              key: 'delete',
              label: '下线',
              danger: true,
              icon: <DeleteOutlined />,
              onClick: () => void message.warning(`演示动作：下线 ${row.code}`),
            },
          ]}
        />
      ),
    },
  ];

  const handleOpenDrawer = (size: FormDrawerSize) => {
    demoForm.resetFields();
    setDrawerSize(size);
    setDrawerOpen(true);
  };

  return (
    <PageContainer
      title="UI 组件画廊（Dev Only）"
      subtitle="实时预览 @eagle/ui 全部设计 Token 与模式组件在浅色 / 深色 / 紧凑密度 / 双语下的真实渲染效果（仅开发模式加载，生产包自动剔除）"
      badge="DESIGN.md 沙盒"
      extra={
        <Space wrap size={8}>
          <Segmented<ThemePreference>
            size="small"
            value={themePref}
            onChange={(val) => setThemePref(val)}
            options={[
              { label: '跟随系统', value: 'system' },
              { label: '浅色', value: 'light' },
              { label: '深色', value: 'dark' },
            ]}
          />
          <Segmented<ThemeDensity>
            size="small"
            value={density}
            onChange={(val) => setDensity(val)}
            options={[
              { label: '舒适密度', value: 'comfortable' },
              { label: '紧凑密度', value: 'compact' },
            ]}
          />
          <Segmented<'zh-CN' | 'en-US'>
            size="small"
            value={locale}
            onChange={(val) => setLocale(val)}
            options={[
              { label: '中文', value: 'zh-CN' },
              { label: 'EN', value: 'en-US' },
            ]}
          />
        </Space>
      }
    >
      {/* 1. 语义色板与格式化工具 */}
      <Card
        title="1. 语义色彩 Token（DESIGN.md 单一真源）"
        extra={<StatusBadge tone="info" label="light-dark() + 媒体查询回退" variant="dot" />}
      >
        <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 lg:grid-cols-4">
          {TOKEN_SWATCHES.map((token) => (
            <div
              key={token.cssVar}
              className="flex items-center gap-3 rounded-lg border border-eagle-border-subtle bg-eagle-surface p-3"
            >
              <div
                className={`h-9 w-9 shrink-0 rounded-lg border border-eagle-border ${token.swatchClass}`}
              />
              <div className="flex min-w-0 flex-1 flex-col gap-0.5">
                <div className="flex items-center justify-between gap-2">
                  <span className="truncate text-xs font-semibold text-eagle-text">
                    {token.name}
                  </span>
                </div>
                <CopyableText value={token.twClass} variant="plain" maxWidthClassName="max-w-36" />
                <span className="truncate text-[11px] text-eagle-muted">{token.usage}</span>
              </div>
            </div>
          ))}
        </div>
      </Card>

      {/* 2. StatCard 与 StatusBadge */}
      <Card
        title="2. KPI 指标卡（StatCard）与业务状态徽标（StatusBadge）"
        extra={
          <Space size={8}>
            <span className="text-xs text-eagle-muted">骨架屏预览</span>
            <Switch size="small" checked={statLoading} onChange={setStatLoading} />
          </Space>
        }
      >
        <div className="flex flex-col gap-4">
          <div className="grid grid-cols-1 gap-4 sm:grid-cols-2 lg:grid-cols-4">
            <StatCard
              title="活跃租户数"
              value={128}
              unit="个"
              icon={<TeamOutlined />}
              loading={statLoading}
              trend={{ value: '12.4%', direction: 'up', sentiment: 'positive', label: '较上周' }}
              footer="含 14 个企业级独立集群"
            />
            <StatCard
              title="实时并发连接"
              value={2468}
              unit="路"
              icon={<ThunderboltOutlined />}
              loading={statLoading}
              extra={<StatusBadge tone="success" label="健康" pulse />}
              footer="STOMP WebSocket 长连接"
            />
            <StatCard
              title="接口错误率"
              value={formatPercent(0.0028, 2)}
              icon={<CloudServerOutlined />}
              loading={statLoading}
              trend={{ value: '0.09%', direction: 'down', sentiment: 'positive', label: '较昨日' }}
              footer="SLA 目标 ≤ 0.10%"
            />
            <StatCard
              title="待审批高危工具"
              value={3}
              unit="项"
              icon={<SafetyCertificateOutlined />}
              loading={statLoading}
              extra={<StatusBadge tone="warning" label="需人工确认" />}
              footer="@eagle/ai Human-in-the-loop"
            />
          </div>

          <div className="flex flex-wrap items-center gap-6 rounded-lg border border-eagle-border-subtle bg-eagle-surface px-4 py-3">
            <div className="flex flex-wrap items-center gap-2">
              <span className="text-xs font-medium text-eagle-muted">Pill 胶囊态：</span>
              {STATUS_BADGE_TONES.map((item) => (
                <StatusBadge
                  key={`pill-${item.tone}`}
                  tone={item.tone}
                  label={item.label}
                  pulse={item.pulse}
                />
              ))}
            </div>
            <div className="flex flex-wrap items-center gap-3">
              <span className="text-xs font-medium text-eagle-muted">Dot 轻量态：</span>
              {STATUS_BADGE_TONES.map((item) => (
                <StatusBadge
                  key={`dot-${item.tone}`}
                  tone={item.tone}
                  label={item.label}
                  variant="dot"
                  pulse={item.pulse}
                />
              ))}
            </div>
          </div>
        </div>
      </Card>

      {/* 3. FilterBar + EagleTable + RowActions + CopyableText */}
      <div className="flex flex-col gap-3">
        <FilterBar
          onSearch={() => tableState.setFilters({ keyword: keywordInput.trim() })}
          onReset={() => {
            setKeywordInput('');
            tableState.reset();
          }}
          hasActiveFilters={tableState.hasActiveFilters}
          extra={
            <Button type="default" icon={<PlusOutlined />} onClick={() => handleOpenDrawer('md')}>
              打开 FormDrawer
            </Button>
          }
        >
          <Input
            allowClear
            placeholder="按服务名 / 编码 / 负责人筛选"
            prefix={<SearchOutlined className="text-eagle-muted" />}
            value={keywordInput}
            onChange={(e) => {
              const next = e.target.value;
              setKeywordInput(next);
              if (next === '' && tableState.filters.keyword) {
                tableState.setFilters({ keyword: '' });
              }
            }}
            className="w-60"
          />
          <Select
            allowClear
            placeholder="运行状态"
            className="w-36"
            value={tableState.filters.status || undefined}
            onChange={(val) => tableState.setFilters({ status: val ?? '' })}
            options={[
              { value: 'RUNNING', label: '运行中' },
              { value: 'PAUSED', label: '已暂停' },
              { value: 'ERROR', label: '异常' },
            ]}
          />
        </FilterBar>

        <EagleTable<DemoRecord>
          panel
          rowKey="id"
          columns={columns}
          pageData={demoPageData}
          onPageChange={(nextPage, nextSize) => tableState.setPagination(nextPage, nextSize)}
          toolbarLeft={
            <>
              <span className="eagle-tabular-nums font-medium text-eagle-text">
                3. CRUD 模式组合示例（共 {filteredRecords.length} 条 · URL 参数前缀 gal_）
              </span>
              {tableState.hasActiveFilters ? <StatusBadge tone="info" label="已筛选" /> : null}
            </>
          }
          toolbarRight={
            <Button
              size="small"
              icon={<ReloadOutlined />}
              onClick={() => void message.success('已刷新演示数据')}
            >
              刷新
            </Button>
          }
        />
      </div>

      {/* 4. FormDrawer 尺寸预设与 QueryState 状态容器 */}
      <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
        <Card
          title="4. FormDrawer 宽度预设与 Zod v4 校验"
          extra={<StatusBadge tone="neutral" label="destroyOnHidden + 吸底按钮" variant="dot" />}
        >
          <div className="flex flex-col gap-3">
            <p className="m-0 text-xs text-eagle-muted">
              覆盖三种中台标准抽屉尺寸，点击下方按钮可测试表单 Zod v4 实时校验与提交 Loading 态：
            </p>
            <Space wrap>
              <Button onClick={() => handleOpenDrawer('sm')}>sm 窄抽屉 (440px)</Button>
              <Button type="primary" onClick={() => handleOpenDrawer('md')}>
                md 标准抽屉 (560px)
              </Button>
              <Button onClick={() => handleOpenDrawer('lg')}>lg 宽抽屉 (720px)</Button>
            </Space>
          </div>
        </Card>

        <Card
          title="5. QueryState 异步态容器（骨架屏 / traceId 错误 / 空态）"
          extra={
            <Segmented<'ready' | 'loading' | 'error' | 'empty'>
              size="small"
              value={queryMode}
              onChange={setQueryMode}
              options={[
                { label: '正常', value: 'ready' },
                { label: '加载中', value: 'loading' },
                { label: '错误态', value: 'error' },
                { label: '空态', value: 'empty' },
              ]}
            />
          }
        >
          <QueryState
            loading={queryMode === 'loading'}
            error={queryMode === 'error' ? demoError : undefined}
            empty={queryMode === 'empty'}
            onRetry={() => {
              setQueryMode('ready');
              void message.success('已触发错误重试并恢复正常态');
            }}
            emptyDescription="当前筛选条件下无匹配数据"
            emptyAction={
              <Button size="small" type="primary" onClick={() => setQueryMode('ready')}>
                恢复演示内容
              </Button>
            }
          >
            <div className="flex flex-col gap-2 rounded-lg border border-eagle-border-subtle bg-eagle-surface p-4 text-xs">
              <div className="flex items-center justify-between">
                <span className="font-medium text-eagle-text">数据已就绪（Ready）</span>
                <StatusBadge tone="success" label="200 OK" />
              </div>
              <span className="text-eagle-muted">
                切换到「错误态」可测试 formatApiError 自动识别后端错误码 40011 并渲染可复制
                traceId。
              </span>
            </div>
          </QueryState>
        </Card>
      </div>

      {/* 6. AntV G2 v5 图表与 EagleUpload 沙盒 */}
      <div className="grid grid-cols-1 gap-4 lg:grid-cols-12">
        <div className="min-w-0 lg:col-span-7">
          <Card
            title="6. EagleChart（AntV G2 v5 浅/深色自动联动）"
            extra={<StatusBadge tone="info" label="classic / classicDark" variant="dot" />}
          >
            <EagleChart spec={latencyChartSpec} height={240} />
          </Card>
        </div>

        <div className="min-w-0 lg:col-span-5">
          <Card
            title="7. EagleUpload（201 / 202 暂存轮询沙盒）"
            extra={
              <Space size={6}>
                <span className="text-xs text-eagle-muted">模拟 202 暂存</span>
                <Switch size="small" checked={uploadSimulate202} onChange={setUploadSimulate202} />
              </Space>
            }
          >
            <EagleUpload
              maxSizeMb={8}
              uploader={async (file, ctx) => {
                if (uploadSimulate202) {
                  ctx.onPending?.();
                  await new Promise((resolve) => window.setTimeout(resolve, 900));
                }
                return {
                  status: 'published',
                  id: Date.now(),
                  name: file.name,
                  url: `/api/files/${Date.now()}`,
                };
              }}
              onUploaded={(res) => {
                void message.success(`画廊沙盒上传完成：${res.name}`);
              }}
            />
          </Card>
        </div>
      </div>

      <FormDrawer
        title={`FormDrawer 演示（${drawerSize}）`}
        subtitle="采用 Zod v4 createZodFieldRules 实时校验，提交后自动模拟 600ms 异步保存"
        size={drawerSize}
        open={drawerOpen}
        onClose={() => setDrawerOpen(false)}
        submitting={drawerSubmitting}
        submitText="提交演示"
        onSubmit={() => void demoForm.submit()}
        footerExtra={`当前宽度预设：${drawerSize}`}
      >
        <Form
          form={demoForm}
          layout="vertical"
          onFinish={async (values) => {
            setDrawerSubmitting(true);
            await new Promise((resolve) => window.setTimeout(resolve, 600));
            setDrawerSubmitting(false);
            setDrawerOpen(false);
            void message.success(`校验通过：${values.name} (${values.code})`);
          }}
        >
          <Form.Item name="name" label="服务名称" rules={DEMO_FORM_RULES.name}>
            <Input placeholder="例如：订单中心网关" />
          </Form.Item>
          <Form.Item name="code" label="服务编码" rules={DEMO_FORM_RULES.code}>
            <Input placeholder="例如：order-gateway" />
          </Form.Item>
          <Form.Item name="email" label="告警通知邮箱（可选）" rules={DEMO_FORM_RULES.email}>
            <Input placeholder="ops@eagle-cloud.local" />
          </Form.Item>
        </Form>
      </FormDrawer>
    </PageContainer>
  );
}
