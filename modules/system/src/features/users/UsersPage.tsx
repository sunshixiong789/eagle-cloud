import {
  LockOutlined,
  PlusOutlined,
  ReloadOutlined,
  SafetyOutlined,
  SearchOutlined,
  UnlockOutlined,
} from '@ant-design/icons';
import {
  accountApi,
  type CreateAccountRequest,
  roleApi,
  type UserResponse,
  userApi,
} from '@eagle/api-sdk';
import { toSpringPageQuery, useAuthStore, z } from '@eagle/core';
import {
  AuthGuard,
  CopyableText,
  createContractZodRules,
  EagleTable,
  FilterBar,
  FormDrawer,
  formatApiError,
  PageContainer,
  QueryState,
  RowActions,
  StatusBadge,
  useTableQueryState,
} from '@eagle/ui';
import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { App as AntdApp, Button, Form, Input, Modal, Select, Space, Tag, Typography } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { useEffect, useMemo, useState } from 'react';

const createAccountRules = createContractZodRules<CreateAccountRequest>()({
  username: z.string().min(3, '用户名至少 3 个字符').max(64, '用户名不超过 64 个字符'),
  password: z.string().min(6, '初始密码至少 6 个字符').max(128, '密码不超过 128 个字符'),
  name: z.string().min(1, '请输入真实姓名').max(64),
  phone: z
    .string()
    .optional()
    .refine((v) => !v || /^1\d{10}$/.test(v), '请输入 11 位手机号'),
  email: z
    .string()
    .optional()
    .refine((v) => !v || /^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(v), '请输入有效邮箱'),
});

const DEFAULT_FILTERS = { keyword: '' };

export function UsersPage() {
  const { message } = AntdApp.useApp();
  const queryClient = useQueryClient();
  const tenantId = useAuthStore((s) => s.user?.tenantId ?? 'default');

  const queryState = useTableQueryState({
    defaultFilters: DEFAULT_FILTERS,
  });
  const [keywordInput, setKeywordInput] = useState(queryState.filters.keyword ?? '');

  useEffect(() => {
    setKeywordInput(queryState.filters.keyword ?? '');
  }, [queryState.filters.keyword]);

  const [createOpen, setCreateOpen] = useState(false);
  const [createForm] = Form.useForm<CreateAccountRequest>();

  const [assignTarget, setAssignTarget] = useState<UserResponse | null>(null);
  const [selectedRoleIds, setSelectedRoleIds] = useState<number[]>([]);

  const appliedKeyword = queryState.filters.keyword ?? '';

  const usersQuery = useQuery({
    queryKey: ['system', 'users', tenantId, queryState.page, queryState.pageSize, appliedKeyword],
    placeholderData: keepPreviousData,
    queryFn: ({ signal }) =>
      userApi.queryUsers(
        {
          ...toSpringPageQuery(queryState.page, queryState.pageSize, 'createTime,desc'),
          username: appliedKeyword || undefined,
        },
        signal,
      ),
  });

  const rolesQuery = useQuery({
    queryKey: ['system', 'roles', 'all-options', tenantId],
    enabled: Boolean(assignTarget),
    staleTime: 5 * 60_000,
    queryFn: ({ signal }) => roleApi.queryRoles({ page: 0, size: 100 }, signal),
  });

  const createMutation = useMutation({
    mutationFn: (values: CreateAccountRequest) => accountApi.createAccount(values),
    onSuccess: () => {
      void message.success('账号已创建并同步用户档案');
      setCreateOpen(false);
      createForm.resetFields();
      void queryClient.invalidateQueries({ queryKey: ['system', 'users'] });
    },
    onError: (err) => {
      void message.error(formatApiError(err).description);
    },
  });

  const assignMutation = useMutation({
    mutationFn: ({ id, roleIds }: { id: number; roleIds: number[] }) =>
      userApi.assignRoles(id, roleIds),
    onSuccess: () => {
      void message.success('角色分配已生效（新授予角色将在重新签发令牌后生效）');
      setAssignTarget(null);
      void queryClient.invalidateQueries({ queryKey: ['system', 'users'] });
    },
    onError: (err) => {
      void message.error(formatApiError(err).description);
    },
  });

  const freezeMutation = useMutation({
    mutationFn: ({ accountId, freeze }: { accountId: number; freeze: boolean }) =>
      freeze
        ? accountApi.freezeAccount(accountId, { reason: 'ADMIN', remark: '管理员后台手动冻结' })
        : accountApi.unfreezeAccount(accountId),
    onSuccess: (_, vars) => {
      void message.success(vars.freeze ? '账号已冻结' : '账号已解冻');
      void queryClient.invalidateQueries({ queryKey: ['system', 'users'] });
    },
    onError: (err) => {
      void message.error(formatApiError(err).description);
    },
  });

  const roleOptions = useMemo(
    () =>
      (rolesQuery.data?.content ?? []).map((r) => ({
        value: r.id,
        label: `${r.roleName} (${r.roleCode})`,
        disabled: r.status === 'DISABLE',
      })),
    [rolesQuery.data],
  );

  const columns: ColumnsType<UserResponse> = [
    {
      title: '用户名 / 姓名',
      key: 'identity',
      render: (_, row) => (
        <div className="flex flex-col gap-0.5">
          <Typography.Text strong>{row.username}</Typography.Text>
          <div className="flex items-center gap-1.5 text-xs text-eagle-muted">
            <span>{row.name || row.nickname || '-'}</span>
            <span>·</span>
            <CopyableText value={String(row.accountId)} display={`#${row.accountId}`} />
          </div>
        </div>
      ),
    },
    {
      title: '联系方式',
      key: 'contact',
      render: (_, row) => (
        <div className="flex flex-col text-xs">
          <span className="eagle-tabular-nums">{row.phone || '-'}</span>
          <Typography.Text type="secondary">{row.email || '-'}</Typography.Text>
        </div>
      ),
    },
    {
      title: '已分配角色',
      dataIndex: 'roles',
      render: (roles: UserResponse['roles']) => (
        <Space wrap size={[4, 4]}>
          {roles && roles.length > 0 ? (
            roles.map((role) => (
              <Tag key={role.id} color={role.roleCode === 'super_admin' ? 'purple' : 'blue'}>
                {role.roleName}
              </Tag>
            ))
          ) : (
            <Typography.Text type="secondary">未分配</Typography.Text>
          )}
        </Space>
      ),
    },
    {
      title: '状态',
      key: 'status',
      width: 120,
      render: (_, row) => (
        <Space size={6} wrap>
          <StatusBadge
            tone={row.online ? 'success' : 'neutral'}
            label={row.online ? '在线' : '离线'}
            pulse={row.online}
          />
          {row.blacklisted ? <StatusBadge tone="danger" label="已冻结" /> : null}
        </Space>
      ),
    },
    {
      title: '最近登录',
      dataIndex: 'lastLoginAt',
      width: 160,
      render: (val: string | null) => (
        <span className="eagle-tabular-nums text-xs text-eagle-muted">{val ?? '-'}</span>
      ),
    },
    {
      title: '操作',
      key: 'actions',
      width: 176,
      fixed: 'end',
      render: (_, row) => (
        <Space size={4}>
          <RowActions
            items={[
              {
                key: 'roles',
                label: '分配角色',
                icon: <SafetyOutlined />,
                onClick: () => {
                  setAssignTarget(row);
                  setSelectedRoleIds((row.roles ?? []).map((r) => r.id));
                },
              },
            ]}
          />
          <AuthGuard platformAdminOnly>
            <RowActions
              items={[
                {
                  key: 'freeze',
                  label: row.blacklisted ? '解冻' : '冻结',
                  danger: !row.blacklisted,
                  icon: row.blacklisted ? <UnlockOutlined /> : <LockOutlined />,
                  confirm: {
                    title: row.blacklisted
                      ? `确认解冻账号 ${row.username}？`
                      : `确认冻结账号 ${row.username}？`,
                  },
                  onClick: () =>
                    freezeMutation.mutate({ accountId: row.accountId, freeze: !row.blacklisted }),
                },
              ]}
            />
          </AuthGuard>
        </Space>
      ),
    },
  ];

  const handleSearch = () => {
    queryState.setFilters({ keyword: keywordInput.trim() });
  };

  const handleReset = () => {
    setKeywordInput('');
    queryState.reset();
  };

  return (
    <PageContainer
      title="用户管理"
      subtitle="对齐 eagle-system-service /system/users 与 eagle-auth-service /accounts 跨服务契约"
      badge="userrole + auth"
      extra={
        <Button type="primary" icon={<PlusOutlined />} onClick={() => setCreateOpen(true)}>
          新建账号
        </Button>
      }
    >
      <FilterBar
        onSearch={handleSearch}
        onReset={handleReset}
        loading={usersQuery.isFetching}
        hasActiveFilters={queryState.hasActiveFilters}
      >
        <Input
          allowClear
          placeholder="按用户名或姓名检索"
          prefix={<SearchOutlined className="text-eagle-muted" />}
          value={keywordInput}
          onChange={(e) => {
            const next = e.target.value;
            setKeywordInput(next);
            if (next === '' && queryState.hasActiveFilters) {
              queryState.setFilters({ keyword: '' });
            }
          }}
          className="w-64"
        />
      </FilterBar>

      <QueryState error={usersQuery.error} onRetry={() => void usersQuery.refetch()}>
        <EagleTable<UserResponse>
          panel
          rowKey="id"
          columns={columns}
          pageData={usersQuery.data}
          loading={usersQuery.isLoading}
          onPageChange={(nextPage, nextSize) => {
            queryState.setPagination(nextPage, nextSize);
          }}
          toolbarLeft={
            <>
              <span className="eagle-tabular-nums font-medium text-eagle-text">
                共 {usersQuery.data?.totalElements ?? 0} 位用户
              </span>
              {appliedKeyword ? (
                <StatusBadge tone="info" label={`关键词：${appliedKeyword}`} />
              ) : null}
            </>
          }
          toolbarRight={
            <Button
              size="small"
              icon={<ReloadOutlined />}
              onClick={() => void usersQuery.refetch()}
              loading={usersQuery.isFetching}
            >
              刷新
            </Button>
          }
        />
      </QueryState>

      <FormDrawer
        title="新建账号"
        subtitle="由管理员创建并经 eagle-auth-service Outbox 自动同步用户档案"
        size="md"
        open={createOpen}
        onClose={() => setCreateOpen(false)}
        submitting={createMutation.isPending}
        submitText="确认创建"
        onSubmit={() => void createForm.submit()}
        footerExtra="创建后默认归属当前租户"
      >
        <Form<CreateAccountRequest>
          form={createForm}
          layout="vertical"
          onFinish={(values) => createMutation.mutate(values)}
        >
          <Form.Item name="username" label="用户名" rules={createAccountRules.username}>
            <Input placeholder="例如：zhangsan" autoComplete="off" />
          </Form.Item>
          <Form.Item name="password" label="初始密码" rules={createAccountRules.password}>
            <Input.Password placeholder="至少 6 位" autoComplete="new-password" />
          </Form.Item>
          <Form.Item name="name" label="真实姓名" rules={createAccountRules.name}>
            <Input placeholder="例如：张三" />
          </Form.Item>
          <Form.Item name="phone" label="手机号（可选）" rules={createAccountRules.phone}>
            <Input placeholder="11 位手机号" />
          </Form.Item>
          <Form.Item name="email" label="邮箱（可选）" rules={createAccountRules.email}>
            <Input placeholder="name@example.com" />
          </Form.Item>
        </Form>
      </FormDrawer>

      <Modal
        title={`分配角色：${assignTarget?.username ?? ''}`}
        open={!!assignTarget}
        onCancel={() => setAssignTarget(null)}
        confirmLoading={assignMutation.isPending}
        onOk={() => {
          if (assignTarget) {
            assignMutation.mutate({ id: assignTarget.id, roleIds: selectedRoleIds });
          }
        }}
      >
        <Typography.Paragraph type="secondary" className="text-xs">
          勾选该用户在当前租户下拥有的角色。根据后端安全规范，新授予角色需重新签发令牌后生效，被收回角色将实时失效。
        </Typography.Paragraph>
        <Select
          mode="multiple"
          className="w-full"
          placeholder="选择角色"
          value={selectedRoleIds}
          onChange={setSelectedRoleIds}
          options={roleOptions}
        />
      </Modal>
    </PageContainer>
  );
}
