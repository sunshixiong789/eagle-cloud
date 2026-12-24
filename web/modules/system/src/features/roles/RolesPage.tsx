import {
  DeleteOutlined,
  EditOutlined,
  PlusOutlined,
  ReloadOutlined,
  SearchOutlined,
} from '@ant-design/icons';
import {
  type CreateRoleRequest,
  type DataScopeType,
  type RoleResponse,
  roleApi,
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
import {
  App as AntdApp,
  Button,
  Form,
  Input,
  InputNumber,
  Select,
  Switch,
  Tag,
  Typography,
} from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { useEffect, useState } from 'react';

const roleFormRules = createContractZodRules<CreateRoleRequest>()({
  roleName: z.string().min(2, '角色名称至少 2 个字符').max(64),
  roleCode: z
    .string()
    .min(2, '角色标识至少 2 个字符')
    .max(64)
    .regex(/^[a-zA-Z0-9_-]+$/, '仅支持字母、数字、下划线与连字符'),
  sortOrder: z.number().int().min(0, '排序值不能为负数'),
});

const DATA_SCOPE_OPTIONS: Array<{ value: DataScopeType; label: string }> = [
  { value: 'ALL', label: 'ALL · 全部数据权限' },
  { value: 'DEPT_AND_CHILD', label: 'DEPT_AND_CHILD · 本部门及以下' },
  { value: 'DEPT', label: 'DEPT · 仅本部门' },
  { value: 'CUSTOM', label: 'CUSTOM · 自定义范围' },
  { value: 'SELF', label: 'SELF · 仅本人数据' },
];

const DEFAULT_FILTERS = { keyword: '' };

export function RolesPage() {
  const { message } = AntdApp.useApp();
  const queryClient = useQueryClient();
  const tenantId = useAuthStore((s) => s.user?.tenantId ?? 'default');

  const queryState = useTableQueryState({ defaultFilters: DEFAULT_FILTERS });
  const [keywordInput, setKeywordInput] = useState(queryState.filters.keyword ?? '');

  useEffect(() => {
    setKeywordInput(queryState.filters.keyword ?? '');
  }, [queryState.filters.keyword]);

  const [drawerOpen, setDrawerOpen] = useState(false);
  const [editingRole, setEditingRole] = useState<RoleResponse | null>(null);
  const [form] = Form.useForm<CreateRoleRequest>();

  const appliedKeyword = queryState.filters.keyword ?? '';

  const rolesQuery = useQuery({
    queryKey: ['system', 'roles', tenantId, queryState.page, queryState.pageSize, appliedKeyword],
    placeholderData: keepPreviousData,
    queryFn: ({ signal }) =>
      roleApi.queryRoles(
        {
          ...toSpringPageQuery(queryState.page, queryState.pageSize, 'sortOrder,asc'),
          roleName: appliedKeyword || undefined,
        },
        signal,
      ),
  });

  const saveMutation = useMutation({
    mutationFn: (values: CreateRoleRequest) =>
      editingRole
        ? roleApi.updateRole(editingRole.id, {
            roleName: values.roleName,
            roleDesc: values.roleDesc,
            sortOrder: values.sortOrder,
          })
        : roleApi.createRole(values),
    onSuccess: () => {
      void message.success(editingRole ? '角色已更新' : '角色创建成功');
      setDrawerOpen(false);
      setEditingRole(null);
      form.resetFields();
      void queryClient.invalidateQueries({ queryKey: ['system', 'roles'] });
    },
    onError: (err) => {
      void message.error(formatApiError(err).description);
    },
  });

  const toggleMutation = useMutation({
    mutationFn: ({ id, enable }: { id: number; enable: boolean }) =>
      enable ? roleApi.enableRole(id) : roleApi.disableRole(id),
    onSuccess: (_, vars) => {
      void message.success(vars.enable ? '角色已启用' : '角色已禁用');
      void queryClient.invalidateQueries({ queryKey: ['system', 'roles'] });
    },
    onError: (err) => {
      void message.error(formatApiError(err).description);
    },
  });

  const deleteMutation = useMutation({
    mutationFn: (id: number) => roleApi.deleteRole(id),
    onSuccess: () => {
      void message.success('角色已删除');
      void queryClient.invalidateQueries({ queryKey: ['system', 'roles'] });
    },
    onError: (err) => {
      // 自动通过 formatApiError 识别后端 409 (20020 角色被成员引用) 并给出中文引导
      const formatted = formatApiError(err);
      void message.error(formatted.description);
    },
  });

  const scopeMutation = useMutation({
    mutationFn: ({ id, scope }: { id: number; scope: DataScopeType }) =>
      roleApi.configureDataScope(id, scope, []),
    onSuccess: () => {
      void message.success('行级数据权限范围已更新');
      void queryClient.invalidateQueries({ queryKey: ['system', 'roles'] });
    },
    onError: (err) => {
      void message.error(formatApiError(err).description);
    },
  });

  const columns: ColumnsType<RoleResponse> = [
    {
      title: '角色名称 / 标识',
      key: 'name',
      render: (_, row) => (
        <div className="flex flex-col gap-1">
          <Typography.Text strong>{row.roleName}</Typography.Text>
          <div>
            <CopyableText value={row.roleCode} copiedMessage={`已复制角色标识 ${row.roleCode}`} />
          </div>
        </div>
      ),
    },
    {
      title: '描述',
      dataIndex: 'roleDesc',
      render: (val: string | null) => (
        <span className="text-xs text-eagle-muted">{val ?? '-'}</span>
      ),
    },
    {
      title: '行级数据权限 (DataScope)',
      dataIndex: 'dataScope',
      width: 230,
      render: (val: string | null, row) => (
        <AuthGuard platformAdminOnly fallback={<Tag color="geekblue">{val ?? 'SELF'}</Tag>}>
          <Select
            size="small"
            className="w-52"
            value={(val as DataScopeType) ?? 'SELF'}
            options={DATA_SCOPE_OPTIONS}
            onChange={(nextScope) => scopeMutation.mutate({ id: row.id, scope: nextScope })}
          />
        </AuthGuard>
      ),
    },
    {
      title: '排序',
      dataIndex: 'sortOrder',
      width: 76,
    },
    {
      title: '启停状态',
      dataIndex: 'status',
      width: 110,
      render: (status: string | null, row) => (
        <Switch
          checked={status !== 'DISABLE'}
          checkedChildren="启用"
          unCheckedChildren="禁用"
          onChange={(checked) => toggleMutation.mutate({ id: row.id, enable: checked })}
        />
      ),
    },
    {
      title: '操作',
      key: 'actions',
      width: 148,
      fixed: 'end',
      render: (_, row) => (
        <RowActions
          items={[
            {
              key: 'edit',
              label: '编辑',
              icon: <EditOutlined />,
              onClick: () => {
                setEditingRole(row);
                form.setFieldsValue({
                  roleName: row.roleName,
                  roleCode: row.roleCode,
                  roleDesc: row.roleDesc ?? '',
                  sortOrder: row.sortOrder,
                });
                setDrawerOpen(true);
              },
            },
            {
              key: 'delete',
              label: '删除',
              danger: true,
              icon: <DeleteOutlined />,
              confirm: {
                title: `确认删除角色「${row.roleName}」？`,
                description: '若仍被租户成员引用，后端将返回 409 (20020) 保护拦截',
              },
              onClick: () => deleteMutation.mutate(row.id),
            },
          ]}
        />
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
      title="角色权限管理"
      subtitle="对齐 eagle-system-service /system/roles（含 409/20020 引用保护与 DataScope 数据权限）"
      badge="userrole"
      extra={
        <Button
          type="primary"
          icon={<PlusOutlined />}
          onClick={() => {
            setEditingRole(null);
            form.resetFields();
            form.setFieldValue('sortOrder', 10);
            setDrawerOpen(true);
          }}
        >
          新建角色
        </Button>
      }
    >
      <FilterBar
        onSearch={handleSearch}
        onReset={handleReset}
        loading={rolesQuery.isFetching}
        hasActiveFilters={queryState.hasActiveFilters}
      >
        <Input
          allowClear
          placeholder="按角色名称或标识筛选"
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

      <QueryState error={rolesQuery.error} onRetry={() => void rolesQuery.refetch()}>
        <EagleTable<RoleResponse>
          panel
          rowKey="id"
          columns={columns}
          pageData={rolesQuery.data}
          loading={rolesQuery.isLoading}
          onPageChange={(nextPage, nextSize) => {
            queryState.setPagination(nextPage, nextSize);
          }}
          toolbarLeft={
            <>
              <span className="eagle-tabular-nums font-medium text-eagle-text">
                共 {rolesQuery.data?.totalElements ?? 0} 个角色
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
              onClick={() => void rolesQuery.refetch()}
              loading={rolesQuery.isFetching}
            >
              刷新
            </Button>
          }
        />
      </QueryState>

      <FormDrawer
        title={editingRole ? `编辑角色：${editingRole.roleName}` : '新建角色'}
        subtitle={
          editingRole
            ? '角色编码创建后不可变更，行级数据权限可在列表中实时调整'
            : '创建租户内角色并定义默认排序权重与业务职责说明'
        }
        size="md"
        open={drawerOpen}
        onClose={() => {
          setDrawerOpen(false);
          setEditingRole(null);
        }}
        submitting={saveMutation.isPending}
        submitText={editingRole ? '保存修改' : '确认创建'}
        onSubmit={() => void form.submit()}
      >
        <Form<CreateRoleRequest>
          form={form}
          layout="vertical"
          onFinish={(values) => saveMutation.mutate(values)}
        >
          <Form.Item name="roleName" label="角色名称" rules={roleFormRules.roleName}>
            <Input placeholder="例如：财务审计员" />
          </Form.Item>
          <Form.Item name="roleCode" label="角色编码" rules={roleFormRules.roleCode}>
            <Input disabled={!!editingRole} placeholder="例如：finance_auditor" />
          </Form.Item>
          <Form.Item name="sortOrder" label="排序权重" rules={roleFormRules.sortOrder}>
            <InputNumber className="w-full" min={0} />
          </Form.Item>
          <Form.Item name="roleDesc" label="角色说明">
            <Input.TextArea rows={3} placeholder="说明该角色的业务职责与权限边界" />
          </Form.Item>
        </Form>
      </FormDrawer>
    </PageContainer>
  );
}
