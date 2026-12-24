import { DeleteOutlined, DownloadOutlined, ReloadOutlined } from '@ant-design/icons';
import { type FileMetadataResponse, fileApi } from '@eagle/api-sdk';
import { toSpringPageQuery, useAuthStore } from '@eagle/core';
import {
  CopyableText,
  EagleTable,
  EagleUpload,
  formatApiError,
  formatBytes,
  PageContainer,
  QueryState,
  RowActions,
  useTableQueryState,
} from '@eagle/ui';
import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { App as AntdApp, Button, Card, Tag, Typography } from 'antd';
import type { ColumnsType } from 'antd/es/table';

const EMPTY_FILTERS: Record<string, string | undefined> = {};

export function FilesPage() {
  const { message } = AntdApp.useApp();
  const queryClient = useQueryClient();
  const tenantId = useAuthStore((s) => s.user?.tenantId ?? 'default');

  const queryState = useTableQueryState({ defaultFilters: EMPTY_FILTERS });

  const filesQuery = useQuery({
    queryKey: ['system', 'files', tenantId, queryState.page, queryState.pageSize],
    placeholderData: keepPreviousData,
    queryFn: ({ signal }) =>
      fileApi.queryPage(toSpringPageQuery(queryState.page, queryState.pageSize, 'id,desc'), signal),
  });

  const deleteMutation = useMutation({
    mutationFn: (id: number) => fileApi.delete(id),
    onSuccess: () => {
      void message.success('文件已软删除并释放租户逻辑配额');
      void queryClient.invalidateQueries({ queryKey: ['system', 'files'] });
    },
    onError: (err) => void message.error(formatApiError(err).description),
  });

  const columns: ColumnsType<FileMetadataResponse> = [
    {
      title: '文件名',
      dataIndex: 'originalName',
      render: (name: string, row) => (
        <div className="flex flex-col gap-1">
          <Typography.Text strong>{name}</Typography.Text>
          <div className="flex flex-wrap items-center gap-1.5 text-xs text-eagle-muted">
            <CopyableText value={String(row.id)} display={`#${row.id}`} />
            <span>·</span>
            <span>{row.contentType}</span>
          </div>
        </div>
      ),
    },
    {
      title: '体积',
      dataIndex: 'size',
      width: 112,
      render: (size: number) => (
        <Tag className="eagle-tabular-nums m-0">{formatBytes(size, 2)}</Tag>
      ),
    },
    { title: '上传者', dataIndex: 'uploadedBy', width: 120 },
    {
      title: '上传时间',
      dataIndex: 'uploadedAt',
      width: 170,
      render: (val: string | null) => (
        <span className="eagle-tabular-nums text-xs text-eagle-muted">{val ?? '-'}</span>
      ),
    },
    {
      title: '操作',
      key: 'actions',
      width: 170,
      fixed: 'end',
      render: (_, row) => (
        <RowActions
          items={[
            {
              key: 'download',
              label: '流式下载',
              icon: <DownloadOutlined />,
              onClick: () => {
                void fileApi.triggerDownload(row.id, row.originalName).catch((err) => {
                  void message.error(formatApiError(err).description);
                });
              },
            },
            {
              key: 'delete',
              label: '删除',
              danger: true,
              icon: <DeleteOutlined />,
              confirm: {
                title: `确认删除文件「${row.originalName}」？`,
              },
              onClick: () => deleteMutation.mutate(row.id),
            },
          ]}
        />
      ),
    },
  ];

  return (
    <PageContainer
      title="文件存储中心"
      subtitle="对齐 eagle-system-service /system/api/files（Idempotency-Key 防重 + 201/202 暂存轮询 + 流式下载）"
      badge="file"
    >
      <Card title="上传文件">
        <EagleUpload
          maxSizeMb={8}
          uploader={async (file, ctx) => {
            const outcome = await fileApi.uploadAndAwaitPublish(file, {
              idempotencyKey: ctx.idempotencyKey,
              onStatusChange: (o) => {
                if (o.status === 'pending') {
                  ctx.onPending?.();
                }
              },
            });
            return {
              status: outcome.status,
              id: outcome.metadata.id,
              name: outcome.metadata.originalName,
              url: outcome.metadata.url,
            };
          }}
          onUploaded={() => {
            void queryClient.invalidateQueries({ queryKey: ['system', 'files'] });
          }}
        />
      </Card>

      <QueryState error={filesQuery.error} onRetry={() => void filesQuery.refetch()}>
        <EagleTable<FileMetadataResponse>
          panel
          rowKey="id"
          columns={columns}
          pageData={filesQuery.data}
          loading={filesQuery.isLoading}
          onPageChange={(nextPage, nextSize) => {
            queryState.setPagination(nextPage, nextSize);
          }}
          toolbarLeft={
            <span className="eagle-tabular-nums font-medium text-eagle-text">
              共 {filesQuery.data?.totalElements ?? 0} 份文件对象
            </span>
          }
          toolbarRight={
            <Button
              size="small"
              icon={<ReloadOutlined />}
              onClick={() => void filesQuery.refetch()}
              loading={filesQuery.isFetching}
            >
              刷新
            </Button>
          }
        />
      </QueryState>
    </PageContainer>
  );
}
