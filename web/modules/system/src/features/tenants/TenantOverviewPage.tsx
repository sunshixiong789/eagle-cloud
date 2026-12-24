import {
  DeleteOutlined,
  EyeOutlined,
  PlusOutlined,
  ReloadOutlined,
  SwapOutlined,
  UserAddOutlined,
} from '@ant-design/icons';
import {
  type AddTenantMemberRequest,
  type CreateTenantRequest,
  roleApi,
  type TenantMemberResponse,
  type TenantResponse,
  tenantApi,
} from '@eagle/api-sdk';
import {
  eagleEventBus,
  hasAnyRole,
  isPlatformAdmin,
  type TenantOption,
  toSpringPageQuery,
  useAuthStore,
  z,
} from '@eagle/core';
import {
  CopyableText,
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
import {
  App,
  Button,
  Card,
  Form,
  Input,
  InputNumber,
  Select,
  Space,
  Switch,
  Tabs,
  Tag,
  Typography,
} from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { useMemo, useState } from 'react';

const createTenantRules = createContractZodRules<CreateTenantRequest>()({
  tenantId: z
    .string()
    .min(2, '租户编码至少 2 位')
    .max(64)
    .regex(/^[a-z0-9-]+$/, '仅支持小写字母、数字和连字符'),
  name: z.string().min(2, '租户名称至少 2 个字符').max(128),
  maxMembers: z.number().int().positive('成员配额必须为正整数').optional(),
});

const addMemberRules = createContractZodRules<AddTenantMemberRequest>()({
  accountId: z.number().int().positive('请输入合法认证账号 ID'),
});

const EMPTY_FILTERS: Record<string, string | undefined> = {};

export function TenantOverviewPage() {
  const { message } = App.useApp();
  const queryClient = useQueryClient();

  const user = useAuthStore((s) => s.user);
  const tenantEnabled = useAuthStore((s) => s.tenantEnabled);
  const switchTenant = useAuthStore((s) => s.switchTenant);
  const superAdminOverrideTenantId = useAuthStore((s) => s.superAdminOverrideTenantId);
  const setSuperAdminOverrideTenant = useAuthStore((s) => s.setSuperAdminOverrideTenant);

  const currentTenantId = user?.tenantId ?? 'default';
  const roles = user?.roles ?? [];
  const canManageMembers = hasAnyRole(roles, ['admin', 'super_admin']);
  const canAdminTenants = isPlatformAdmin(roles, tenantEnabled);

  const [switchingId, setSwitchingId] = useState<string | null>(null);
  const memberQueryState = useTableQueryState({
    defaultFilters: EMPTY_FILTERS,
    paramPrefix: 'member_',
  });
  const tenantQueryState = useTableQueryState({
    defaultFilters: EMPTY_FILTERS,
    paramPrefix: 'tenant_',
  });

  const [createTenantOpen, setCreateTenantOpen] = useState(false);
  const [createTenantForm] = Form.useForm<CreateTenantRequest>();

  const [addMemberOpen, setAddMemberOpen] = useState(false);
  const [addMemberForm] = Form.useForm<AddTenantMemberRequest>();

  const myTenantsQuery = useQuery({
    queryKey: ['system', 'tenants', 'mine', currentTenantId],
    queryFn: ({ signal }) => tenantApi.listMyTenants(signal),
  });

  const membersQuery = useQuery({
    queryKey: [
      'system',
      'tenant',
      'members',
      currentTenantId,
      memberQueryState.page,
      memberQueryState.pageSize,
    ],
    enabled: canManageMembers,
    placeholderData: keepPreviousData,
    queryFn: ({ signal }) =>
      tenantApi.listMembers(
        toSpringPageQuery(memberQueryState.page, memberQueryState.pageSize),
        signal,
      ),
  });

  const allTenantsQuery = useQuery({
    queryKey: ['system', 'tenants', 'admin-list', tenantQueryState.page, tenantQueryState.pageSize],
    enabled: canAdminTenants,
    placeholderData: keepPreviousData,
    queryFn: ({ signal }) =>
      tenantApi.listTenants(
        toSpringPageQuery(tenantQueryState.page, tenantQueryState.pageSize),
        signal,
      ),
  });

  const rolesQuery = useQuery({
    queryKey: ['system', 'roles', 'tenant-member-options', currentTenantId],
    enabled: canManageMembers,
    staleTime: 5 * 60_000,
    queryFn: ({ signal }) => roleApi.queryRoles({ page: 0, size: 100 }, signal),
  });

  const roleNameMap = useMemo(() => {
    const map = new Map<number, string>();
    for (const r of rolesQuery.data?.content ?? []) {
      map.set(r.id, r.roleName);
    }
    return map;
  }, [rolesQuery.data]);

  const roleOptions = useMemo(
    () =>
      (rolesQuery.data?.content ?? []).map((r) => ({
        value: r.id,
        label: `${r.roleName} (${r.roleCode})`,
      })),
    [rolesQuery.data],
  );

  const createTenantMutation = useMutation({
    mutationFn: (values: CreateTenantRequest) => tenantApi.createTenant(values),
    onSuccess: () => {
      void message.success('新租户创建成功');
      setCreateTenantOpen(false);
      createTenantForm.resetFields();
      void queryClient.invalidateQueries({ queryKey: ['system', 'tenants'] });
    },
    onError: (err) => void message.error(formatApiError(err).description),
  });

  const toggleTenantStatusMutation = useMutation({
    mutationFn: ({ tenantId, suspend }: { tenantId: string; suspend: boolean }) =>
      suspend ? tenantApi.suspendTenant(tenantId) : tenantApi.activateTenant(tenantId),
    onSuccess: (_, vars) => {
      void message.success(vars.suspend ? '租户已停用' : '租户已恢复启用');
      void queryClient.invalidateQueries({ queryKey: ['system', 'tenants'] });
    },
    onError: (err) => void message.error(formatApiError(err).description),
  });

  const addMemberMutation = useMutation({
    mutationFn: (values: AddTenantMemberRequest) =>
      tenantApi.addMember({
        accountId: values.accountId,
        roleIds: values.roleIds ?? [],
        owner: Boolean(values.owner),
      }),
    onSuccess: () => {
      void message.success('租户成员已加入');
      setAddMemberOpen(false);
      addMemberForm.resetFields();
      void queryClient.invalidateQueries({ queryKey: ['system', 'tenant', 'members'] });
    },
    onError: (err) => void message.error(formatApiError(err).description),
  });

  const removeMemberMutation = useMutation({
    mutationFn: (accountId: number) => tenantApi.removeMember(accountId),
    onSuccess: () => {
      void message.success('已将该成员移出当前租户');
      void queryClient.invalidateQueries({ queryKey: ['system', 'tenant', 'members'] });
    },
    onError: (err) => void message.error(formatApiError(err).description),
  });

  const handleSwitch = async (tenant: TenantOption) => {
    setSwitchingId(tenant.tenantId);
    try {
      await switchTenant(tenant.tenantId);
      eagleEventBus.emit('tenant:switched', { tenantId: tenant.tenantId });
      await queryClient.invalidateQueries();
      void message.success(`已切换至租户「${tenant.name}」并刷新令牌上下文`);
    } catch (error) {
      void message.error(formatApiError(error).description);
    } finally {
      setSwitchingId(null);
    }
  };

  const memberColumns: ColumnsType<TenantMemberResponse> = [
    {
      title: '认证账号 ID',
      dataIndex: 'accountId',
      render: (id: number) => <CopyableText value={String(id)} display={`#${id}`} />,
    },
    {
      title: '身份',
      dataIndex: 'owner',
      width: 140,
      render: (owner: boolean) => (
        <StatusBadge
          tone={owner ? 'warning' : 'neutral'}
          label={owner ? 'Tenant Owner' : 'Member'}
        />
      ),
    },
    {
      title: '租户内角色',
      dataIndex: 'roleIds',
      render: (ids: number[]) => (
        <Space wrap size={[4, 4]}>
          {ids.map((id) => (
            <Tag key={id} color="blue">
              {roleNameMap.get(id) ?? `Role #${id}`}
            </Tag>
          ))}
        </Space>
      ),
    },
    {
      title: '加入时间',
      dataIndex: 'joinedAt',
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
              key: 'remove',
              label: '移出',
              danger: true,
              icon: <DeleteOutlined />,
              confirm: {
                title: `确认移出成员 #${row.accountId}？`,
                description: '后端保护规则：禁止移除租户最后一名活跃 Owner',
              },
              onClick: () => removeMemberMutation.mutate(row.accountId),
            },
          ]}
        />
      ),
    },
  ];

  const adminTenantColumns: ColumnsType<TenantResponse> = [
    {
      title: '租户名称 / 编码',
      key: 'name',
      render: (_, row) => (
        <div className="flex flex-col gap-1">
          <Typography.Text strong>{row.name}</Typography.Text>
          <div>
            <CopyableText value={row.tenantId} copiedMessage={`已复制租户编码 ${row.tenantId}`} />
          </div>
        </div>
      ),
    },
    {
      title: '状态',
      dataIndex: 'status',
      width: 112,
      render: (status: string) => (
        <StatusBadge
          tone={status === 'ACTIVE' ? 'success' : 'warning'}
          label={status === 'ACTIVE' ? '运行中' : status}
        />
      ),
    },
    {
      title: '成员配额',
      dataIndex: 'maxMembers',
      width: 110,
      render: (val: number | null) => (
        <span className="eagle-tabular-nums">{val ? `${val} 人` : '不限'}</span>
      ),
    },
    {
      title: '联系人',
      key: 'contact',
      render: (_, row) => (
        <span className="text-xs text-eagle-muted">
          {row.contactName ?? '-'} {row.contactPhone ?? ''}
        </span>
      ),
    },
    {
      title: '到期时间',
      dataIndex: 'expireTime',
      width: 170,
      render: (val: string | null) => (
        <span className="eagle-tabular-nums text-xs text-eagle-muted">{val ?? '永久'}</span>
      ),
    },
    {
      title: '操作',
      key: 'actions',
      width: 184,
      fixed: 'end',
      render: (_, row) => {
        const isOverriding = superAdminOverrideTenantId === row.tenantId;
        return (
          <RowActions
            items={[
              {
                key: 'override',
                label: isOverriding ? '退出透视' : '超管透视',
                icon: <EyeOutlined />,
                onClick: () => {
                  setSuperAdminOverrideTenant(isOverriding ? null : row.tenantId);
                  void message.info(
                    isOverriding
                      ? '已退出跨租户透视模式'
                      : `已开启超管跨租户排查头 X-Tenant-Id=${row.tenantId}`,
                  );
                },
              },
              {
                key: 'toggle',
                label: row.status === 'ACTIVE' ? '停用' : '启用',
                danger: row.status === 'ACTIVE',
                onClick: () =>
                  toggleTenantStatusMutation.mutate({
                    tenantId: row.tenantId,
                    suspend: row.status === 'ACTIVE',
                  }),
              },
            ]}
          />
        );
      },
    },
  ];

  const tabItems = [
    {
      key: 'mine',
      label: '我的可用租户',
      children: (
        <QueryState
          loading={myTenantsQuery.isLoading}
          error={myTenantsQuery.error}
          onRetry={() => void myTenantsQuery.refetch()}
          empty={!myTenantsQuery.isLoading && (myTenantsQuery.data?.length ?? 0) === 0}
          emptyDescription="暂无可切换的租户"
        >
          <div className="grid grid-cols-1 gap-4 md:grid-cols-2 xl:grid-cols-3">
            {(myTenantsQuery.data ?? []).map((tenant) => {
              const isCurrent = tenant.current || tenant.tenantId === currentTenantId;
              return (
                <Card
                  key={tenant.tenantId}
                  className={isCurrent ? 'border-eagle-brand' : undefined}
                  title={
                    <div className="flex items-center justify-between gap-2">
                      <span className="truncate">{tenant.name}</span>
                      {isCurrent ? <StatusBadge tone="info" label="当前租户" pulse /> : null}
                    </div>
                  }
                  actions={[
                    <Button
                      key="switch"
                      type={isCurrent ? 'default' : 'primary'}
                      disabled={isCurrent}
                      loading={switchingId === tenant.tenantId}
                      icon={<SwapOutlined />}
                      onClick={() => void handleSwitch(tenant)}
                    >
                      {isCurrent ? '已绑定当前令牌' : '切换到此租户'}
                    </Button>,
                  ]}
                >
                  <div className="flex flex-col gap-2.5 text-sm">
                    <div className="flex items-center justify-between gap-2">
                      <span className="text-xs text-eagle-muted">租户编码</span>
                      <CopyableText value={tenant.tenantId} />
                    </div>
                    <div className="flex items-center justify-between gap-2">
                      <span className="text-xs text-eagle-muted">身份属性</span>
                      <StatusBadge
                        tone={tenant.owner ? 'warning' : 'neutral'}
                        label={tenant.owner ? 'Tenant Owner' : 'Member'}
                      />
                    </div>
                    <div className="flex items-center justify-between gap-2">
                      <span className="text-xs text-eagle-muted">最近活跃</span>
                      <span className="eagle-tabular-nums text-xs text-eagle-text">
                        {tenant.lastActiveAt ?? '-'}
                      </span>
                    </div>
                  </div>
                </Card>
              );
            })}
          </div>
        </QueryState>
      ),
    },
    ...(canManageMembers
      ? [
          {
            key: 'members',
            label: '当前租户成员治理',
            children: (
              <QueryState error={membersQuery.error} onRetry={() => void membersQuery.refetch()}>
                <EagleTable<TenantMemberResponse>
                  panel
                  rowKey="accountId"
                  columns={memberColumns}
                  pageData={membersQuery.data}
                  loading={membersQuery.isLoading}
                  onPageChange={(nextPage, nextSize) => {
                    memberQueryState.setPagination(nextPage, nextSize);
                  }}
                  toolbarLeft={
                    <span className="eagle-tabular-nums font-medium text-eagle-text">
                      当前租户（{currentTenantId}）共 {membersQuery.data?.totalElements ?? 0} 位成员
                    </span>
                  }
                  toolbarRight={
                    <Space size={8}>
                      <Button
                        size="small"
                        icon={<ReloadOutlined />}
                        onClick={() => void membersQuery.refetch()}
                        loading={membersQuery.isFetching}
                      >
                        刷新
                      </Button>
                      <Button
                        size="small"
                        type="primary"
                        icon={<UserAddOutlined />}
                        onClick={() => setAddMemberOpen(true)}
                      >
                        添加成员
                      </Button>
                    </Space>
                  }
                />
              </QueryState>
            ),
          },
        ]
      : []),
    ...(canAdminTenants
      ? [
          {
            key: 'admin',
            label: '平台租户管理 (超管)',
            children: (
              <QueryState
                error={allTenantsQuery.error}
                onRetry={() => void allTenantsQuery.refetch()}
              >
                <EagleTable<TenantResponse>
                  panel
                  rowKey="tenantId"
                  columns={adminTenantColumns}
                  pageData={allTenantsQuery.data}
                  loading={allTenantsQuery.isLoading}
                  onPageChange={(nextPage, nextSize) => {
                    tenantQueryState.setPagination(nextPage, nextSize);
                  }}
                  toolbarLeft={
                    <>
                      <span className="eagle-tabular-nums font-medium text-eagle-text">
                        共 {allTenantsQuery.data?.totalElements ?? 0} 个租户
                      </span>
                      {superAdminOverrideTenantId ? (
                        <StatusBadge
                          tone="warning"
                          label={`超管透视中：${superAdminOverrideTenantId}`}
                        />
                      ) : null}
                    </>
                  }
                  toolbarRight={
                    <Space size={8}>
                      <Button
                        size="small"
                        icon={<ReloadOutlined />}
                        onClick={() => void allTenantsQuery.refetch()}
                        loading={allTenantsQuery.isFetching}
                      >
                        刷新
                      </Button>
                      <Button
                        size="small"
                        type="primary"
                        icon={<PlusOutlined />}
                        onClick={() => setCreateTenantOpen(true)}
                      >
                        新建业务租户
                      </Button>
                    </Space>
                  }
                />
              </QueryState>
            ),
          },
        ]
      : []),
  ];

  return (
    <PageContainer
      title="多租户与成员治理"
      subtitle="对接 /system/api/tenants/mine、/system/api/tenant/members 与平台租户管理契约"
      badge="tenant"
    >
      <Tabs items={tabItems} />

      <FormDrawer
        title="新建业务租户"
        subtitle="由平台超管创建隔离业务租户并配置初始配额与联系人"
        size="md"
        open={createTenantOpen}
        onClose={() => setCreateTenantOpen(false)}
        submitting={createTenantMutation.isPending}
        submitText="确认创建"
        onSubmit={() => void createTenantForm.submit()}
      >
        <Form<CreateTenantRequest>
          form={createTenantForm}
          layout="vertical"
          onFinish={(values) => createTenantMutation.mutate(values)}
        >
          <Form.Item name="tenantId" label="租户业务编码" rules={createTenantRules.tenantId}>
            <Input placeholder="例如：south-hub" />
          </Form.Item>
          <Form.Item name="name" label="租户名称" rules={createTenantRules.name}>
            <Input placeholder="例如：华南研发中心" />
          </Form.Item>
          <Form.Item name="domain" label="自定义域名（可选）">
            <Input placeholder="south.eagle-cloud.local" />
          </Form.Item>
          <Form.Item name="maxMembers" label="成员配额上限" rules={createTenantRules.maxMembers}>
            <InputNumber className="w-full" min={1} placeholder="100" />
          </Form.Item>
          <Form.Item name="contactName" label="联系人">
            <Input placeholder="联系人姓名" />
          </Form.Item>
          <Form.Item name="contactPhone" label="联系电话">
            <Input placeholder="13800138000" />
          </Form.Item>
        </Form>
      </FormDrawer>

      <FormDrawer
        title={`添加成员至租户 ${currentTenantId}`}
        subtitle="绑定已存在的认证账号 ID 并分配租户内初始角色"
        size="sm"
        open={addMemberOpen}
        onClose={() => setAddMemberOpen(false)}
        submitting={addMemberMutation.isPending}
        submitText="确认添加"
        onSubmit={() => void addMemberForm.submit()}
      >
        <Form<AddTenantMemberRequest>
          form={addMemberForm}
          layout="vertical"
          initialValues={{ owner: false, roleIds: [] }}
          onFinish={(values) => addMemberMutation.mutate(values)}
        >
          <Form.Item name="accountId" label="认证账号 ID" rules={addMemberRules.accountId}>
            <InputNumber className="w-full" min={1} placeholder="输入已存在账号 ID，如 10042" />
          </Form.Item>
          <Form.Item name="roleIds" label="初始角色">
            <Select mode="multiple" placeholder="选择角色" options={roleOptions} />
          </Form.Item>
          <Form.Item name="owner" label="设为 Tenant Owner" valuePropName="checked">
            <Switch />
          </Form.Item>
        </Form>
      </FormDrawer>
    </PageContainer>
  );
}
