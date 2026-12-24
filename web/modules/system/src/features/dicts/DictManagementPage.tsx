import { EyeOutlined, PlusOutlined, ReloadOutlined } from '@ant-design/icons';
import { type DictItemResponse, type DictResponse, dictApi } from '@eagle/api-sdk';
import { toSpringPageQuery } from '@eagle/core';
import {
  AuthGuard,
  CopyableText,
  EagleTable,
  FormDrawer,
  PageContainer,
  QueryState,
  RowActions,
  StatusBadge,
  useTableQueryState,
} from '@eagle/ui';
import { keepPreviousData, useQuery } from '@tanstack/react-query';
import { App, Button, Table } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { useState } from 'react';

const EMPTY_FILTERS: Record<string, string | undefined> = {};

export function DictManagementPage() {
  const { message } = App.useApp();
  const queryState = useTableQueryState({ defaultFilters: EMPTY_FILTERS });
  const [selectedDict, setSelectedDict] = useState<DictResponse | null>(null);

  const dictQuery = useQuery({
    queryKey: ['system', 'dicts', queryState.page, queryState.pageSize],
    placeholderData: keepPreviousData,
    queryFn: ({ signal }) =>
      dictApi.queryDicts(toSpringPageQuery(queryState.page, queryState.pageSize), signal),
  });

  const itemsQuery = useQuery({
    queryKey: ['system', 'dict-items', selectedDict?.id],
    queryFn: ({ signal }) =>
      selectedDict ? dictApi.queryDictItems(selectedDict.id, signal) : Promise.resolve([]),
    enabled: Boolean(selectedDict),
  });

  const columns: ColumnsType<DictResponse> = [
    {
      title: '字典编码',
      dataIndex: 'dictType',
      render: (val: string) => <CopyableText value={val} copiedMessage={`已复制字典编码 ${val}`} />,
    },
    { title: '字典名称', dataIndex: 'dictName' },
    {
      title: '内置标识',
      dataIndex: 'systemFlag',
      width: 120,
      render: (flag: boolean) => (
        <StatusBadge tone={flag ? 'info' : 'neutral'} label={flag ? '系统内置' : '业务自定义'} />
      ),
    },
    {
      title: '状态',
      dataIndex: 'status',
      width: 108,
      render: (status: string) => (
        <StatusBadge
          tone={status === 'ACTIVE' ? 'success' : 'neutral'}
          label={status === 'ACTIVE' ? '启用' : status}
        />
      ),
    },
    {
      title: '说明',
      dataIndex: 'description',
      ellipsis: true,
      render: (val: string | null) => (
        <span className="text-xs text-eagle-muted">{val ?? '-'}</span>
      ),
    },
    {
      title: '创建时间',
      dataIndex: 'createTime',
      width: 170,
      render: (val: string | null) => (
        <span className="eagle-tabular-nums text-xs text-eagle-muted">{val ?? '-'}</span>
      ),
    },
    {
      title: '操作',
      key: 'actions',
      width: 128,
      fixed: 'end',
      render: (_, record) => (
        <RowActions
          items={[
            {
              key: 'items',
              label: '查看字典项',
              icon: <EyeOutlined />,
              onClick: () => setSelectedDict(record),
            },
          ]}
        />
      ),
    },
  ];

  const itemColumns: ColumnsType<DictItemResponse> = [
    {
      title: '项编码',
      dataIndex: 'itemValue',
      render: (val: string) => <CopyableText value={val} />,
    },
    { title: '展示名称', dataIndex: 'name' },
    { title: '排序', dataIndex: 'sortOrder', width: 72 },
    {
      title: '状态',
      dataIndex: 'status',
      width: 104,
      render: (s: string) => (
        <StatusBadge
          tone={s === 'ACTIVE' ? 'success' : 'neutral'}
          label={s === 'ACTIVE' ? '启用' : s}
        />
      ),
    },
    {
      title: '描述',
      dataIndex: 'description',
      ellipsis: true,
      render: (val: string | null) => (
        <span className="text-xs text-eagle-muted">{val ?? '-'}</span>
      ),
    },
  ];

  return (
    <PageContainer
      title="数据字典管理"
      subtitle="对齐 Spring Data 0-based Page<DictResponse> 分页与平台管理员写权限守卫"
      badge="GET /system/dicts"
      extra={
        <AuthGuard platformAdminOnly>
          <Button
            type="primary"
            icon={<PlusOutlined />}
            onClick={() =>
              void message.info(
                '已通过 @eagleAuthz.isPlatformAdmin() 前端权限守卫校验，可接入新建表单抽屉',
              )
            }
          >
            新建字典
          </Button>
        </AuthGuard>
      }
    >
      <QueryState error={dictQuery.error} onRetry={() => void dictQuery.refetch()}>
        <EagleTable<DictResponse>
          panel
          rowKey="id"
          loading={dictQuery.isLoading}
          columns={columns}
          pageData={dictQuery.data}
          onPageChange={(current, pageSize) => queryState.setPagination(current, pageSize)}
          toolbarLeft={
            <span className="eagle-tabular-nums font-medium text-eagle-text">
              共 {dictQuery.data?.totalElements ?? 0} 组数据字典
            </span>
          }
          toolbarRight={
            <Button
              size="small"
              icon={<ReloadOutlined />}
              onClick={() => void dictQuery.refetch()}
              loading={dictQuery.isFetching}
            >
              刷新
            </Button>
          }
        />
      </QueryState>

      <FormDrawer
        title={selectedDict ? `字典项列表 · ${selectedDict.dictName}` : '字典项列表'}
        subtitle={selectedDict ? `字典编码：${selectedDict.dictType}` : undefined}
        size="lg"
        open={Boolean(selectedDict)}
        onClose={() => setSelectedDict(null)}
        footer={null}
      >
        <QueryState
          error={itemsQuery.error}
          onRetry={() => void itemsQuery.refetch()}
          empty={!itemsQuery.isLoading && (itemsQuery.data?.length ?? 0) === 0}
          emptyDescription="该字典暂未配置字典项"
        >
          <Table<DictItemResponse>
            rowKey="id"
            loading={itemsQuery.isLoading}
            columns={itemColumns}
            dataSource={itemsQuery.data ?? []}
            pagination={false}
            size="small"
          />
        </QueryState>
      </FormDrawer>
    </PageContainer>
  );
}
