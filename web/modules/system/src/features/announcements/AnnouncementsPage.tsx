import { NotificationOutlined, ReloadOutlined, StopOutlined } from '@ant-design/icons';
import {
  type AnnouncementAdminView,
  type AnnouncementCategory,
  type AnnouncementTargetType,
  announcementApi,
  type PublishAnnouncementRequest,
} from '@eagle/api-sdk';
import { toSpringPageQuery, useAuthStore, z } from '@eagle/core';
import {
  createContractZodRules,
  EagleTable,
  FormDrawer,
  formatApiError,
  PageContainer,
  QueryState,
  RowActions,
  StatusBadge,
  useTableQueryState,
} from '@eagle/ui';
import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { App as AntdApp, Button, Form, Input, Select, Tag, Typography } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { useState } from 'react';

const publishRules = createContractZodRules<PublishAnnouncementRequest>()({
  title: z.string().min(2, '公告标题至少 2 个字符').max(200),
  content: z.string().min(4, '公告正文至少 4 个字符'),
});

const CATEGORY_OPTIONS: Array<{ value: AnnouncementCategory; label: string }> = [
  { value: 'SYSTEM', label: 'SYSTEM · 系统通知' },
  { value: 'MAINTENANCE', label: 'MAINTENANCE · 停服维护' },
  { value: 'ACTIVITY', label: 'ACTIVITY · 功能/活动' },
  { value: 'POLICY', label: 'POLICY · 政策更新' },
  { value: 'OTHER', label: 'OTHER · 其他' },
];

const TARGET_OPTIONS: Array<{ value: AnnouncementTargetType; label: string }> = [
  { value: 'ALL', label: 'ALL · 全体租户成员' },
  { value: 'ROLE', label: 'ROLE · 指定角色可见' },
  { value: 'TAG', label: 'TAG · 指定标签可见' },
];

const EMPTY_FILTERS: Record<string, string | undefined> = {};

export function AnnouncementsPage() {
  const { message } = AntdApp.useApp();
  const queryClient = useQueryClient();
  const tenantId = useAuthStore((s) => s.user?.tenantId ?? 'default');

  const queryState = useTableQueryState({ defaultFilters: EMPTY_FILTERS });
  const [publishOpen, setPublishOpen] = useState(false);
  const [form] = Form.useForm<PublishAnnouncementRequest & { rolesCsv?: string }>();

  const listQuery = useQuery({
    queryKey: ['system', 'announcements', 'admin', tenantId, queryState.page, queryState.pageSize],
    placeholderData: keepPreviousData,
    queryFn: ({ signal }) =>
      announcementApi.listAdmin(
        toSpringPageQuery(queryState.page, queryState.pageSize, 'createTime,desc'),
        signal,
      ),
  });

  const publishMutation = useMutation({
    mutationFn: (values: PublishAnnouncementRequest & { rolesCsv?: string }) => {
      const roles = values.rolesCsv
        ?.split(',')
        .map((s) => s.trim())
        .filter(Boolean);
      return announcementApi.publish({
        category: values.category,
        title: values.title,
        content: values.content,
        targetType: values.targetType,
        targetFilter: values.targetType === 'ROLE' && roles?.length ? { roles, tags: [] } : null,
      });
    },
    onSuccess: () => {
      void message.success('公告已发布并通过 STOMP 租户频道实时推送');
      setPublishOpen(false);
      form.resetFields();
      void queryClient.invalidateQueries({ queryKey: ['system', 'announcements'] });
    },
    onError: (err) => void message.error(formatApiError(err).description),
  });

  const revokeMutation = useMutation({
    mutationFn: (id: number) => announcementApi.revoke(id),
    onSuccess: () => {
      void message.success('公告已撤回并失效缓存');
      void queryClient.invalidateQueries({ queryKey: ['system', 'announcements'] });
    },
    onError: (err) => void message.error(formatApiError(err).description),
  });

  const columns: ColumnsType<AnnouncementAdminView> = [
    {
      title: '分类',
      dataIndex: 'category',
      width: 132,
      render: (cat: string) => (
        <StatusBadge
          tone={cat === 'MAINTENANCE' ? 'warning' : cat === 'POLICY' ? 'neutral' : 'info'}
          label={cat}
        />
      ),
    },
    {
      title: '公告标题 / 内容',
      key: 'title',
      render: (_, row) => (
        <div className="flex flex-col gap-0.5">
          <Typography.Text strong>{row.title}</Typography.Text>
          <Typography.Text type="secondary" ellipsis className="max-w-lg text-xs">
            {row.content}
          </Typography.Text>
        </div>
      ),
    },
    {
      title: '受众范围',
      key: 'target',
      width: 164,
      render: (_, row) => (
        <Tag color={row.targetType === 'ALL' ? 'green' : 'purple'} className="m-0">
          {row.targetType}
          {row.targetFilter?.roles?.length ? ` (${row.targetFilter.roles.join(',')})` : ''}
        </Tag>
      ),
    },
    {
      title: '状态',
      dataIndex: 'revoked',
      width: 112,
      render: (revoked: boolean) => (
        <StatusBadge
          tone={revoked ? 'neutral' : 'success'}
          label={revoked ? '已撤回' : '生效中'}
          pulse={!revoked}
        />
      ),
    },
    {
      title: '发布时间',
      dataIndex: 'publishTime',
      width: 170,
      render: (val: string | null) => (
        <span className="eagle-tabular-nums text-xs text-eagle-muted">{val ?? '-'}</span>
      ),
    },
    {
      title: '操作',
      key: 'actions',
      width: 108,
      fixed: 'end',
      render: (_, row) => (
        <RowActions
          items={[
            {
              key: 'revoke',
              label: '撤回',
              danger: true,
              hidden: row.revoked,
              icon: <StopOutlined />,
              confirm: {
                title: `确认撤回公告「${row.title}」？`,
              },
              onClick: () => revokeMutation.mutate(row.id),
            },
          ]}
        />
      ),
    },
  ];

  const targetTypeValue = Form.useWatch('targetType', form);

  return (
    <PageContainer
      title="公告管理中心"
      subtitle="对齐 eagle-system-service /system/admin/announcements（发布后自动广播至 /topic/tenants/{tenantId}/announcements）"
      badge="message"
      extra={
        <Button
          type="primary"
          icon={<NotificationOutlined />}
          onClick={() => {
            form.setFieldsValue({ category: 'SYSTEM', targetType: 'ALL' });
            setPublishOpen(true);
          }}
        >
          发布新公告
        </Button>
      }
    >
      <QueryState error={listQuery.error} onRetry={() => void listQuery.refetch()}>
        <EagleTable<AnnouncementAdminView>
          panel
          rowKey="id"
          columns={columns}
          pageData={listQuery.data}
          loading={listQuery.isLoading}
          onPageChange={(nextPage, nextSize) => {
            queryState.setPagination(nextPage, nextSize);
          }}
          toolbarLeft={
            <span className="eagle-tabular-nums font-medium text-eagle-text">
              共 {listQuery.data?.totalElements ?? 0} 条租户公告
            </span>
          }
          toolbarRight={
            <Button
              size="small"
              icon={<ReloadOutlined />}
              onClick={() => void listQuery.refetch()}
              loading={listQuery.isFetching}
            >
              刷新
            </Button>
          }
        />
      </QueryState>

      <FormDrawer
        title="发布全员 / 定向公告"
        subtitle="提交后将经 STOMP 实时推送至当前租户在线成员"
        size="md"
        open={publishOpen}
        onClose={() => setPublishOpen(false)}
        submitting={publishMutation.isPending}
        submitText="确认发布"
        onSubmit={() => void form.submit()}
        footerExtra={`推送频道：/topic/tenants/${tenantId}/announcements`}
      >
        <Form
          form={form}
          layout="vertical"
          initialValues={{ category: 'SYSTEM', targetType: 'ALL' }}
          onFinish={(values) => publishMutation.mutate(values)}
        >
          <Form.Item name="category" label="公告分类" rules={[{ required: true }]}>
            <Select options={CATEGORY_OPTIONS} />
          </Form.Item>
          <Form.Item name="targetType" label="可见范围" rules={[{ required: true }]}>
            <Select options={TARGET_OPTIONS} />
          </Form.Item>
          {targetTypeValue === 'ROLE' ? (
            <Form.Item name="rolesCsv" label="目标角色编码（逗号分隔）">
              <Input placeholder="例如：admin,super_admin" />
            </Form.Item>
          ) : null}
          <Form.Item name="title" label="公告标题" rules={publishRules.title}>
            <Input placeholder="输入简洁明确的公告标题" />
          </Form.Item>
          <Form.Item name="content" label="公告内容" rules={publishRules.content}>
            <Input.TextArea rows={4} placeholder="支持说明维护窗口、版本更新要点等" />
          </Form.Item>
        </Form>
      </FormDrawer>
    </PageContainer>
  );
}
