import { DisconnectOutlined, ReloadOutlined } from '@ant-design/icons';
import { monitorApi, type OnlineUserResponse } from '@eagle/api-sdk';
import {
  AuthGuard,
  CopyableText,
  formatApiError,
  PageContainer,
  QueryState,
  RowActions,
  StatusBadge,
} from '@eagle/ui';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { App, Button, Table, Tag } from 'antd';
import type { ColumnsType } from 'antd/es/table';

export function OnlineUsersPage() {
  const { message } = App.useApp();
  const queryClient = useQueryClient();

  const query = useQuery({
    queryKey: ['ops', 'monitor', 'online-users'],
    queryFn: () => monitorApi.listOnlineUsers(0, 50),
  });

  const kickMutation = useMutation({
    mutationFn: (tokenId: string) => monitorApi.forceLogout(tokenId),
    onSuccess: () => {
      void message.success('已按 JWT JTI 写入 Redis 黑名单并强制下线');
      void queryClient.invalidateQueries({ queryKey: ['ops', 'monitor', 'online-users'] });
    },
    onError: (err) => {
      void message.error(formatApiError(err).description);
    },
  });

  const columns: ColumnsType<OnlineUserResponse> = [
    {
      title: '用户名',
      dataIndex: 'username',
      render: (name: string) => (
        <div className="flex items-center gap-2">
          <StatusBadge tone="success" label="在线" variant="dot" pulse />
          <span className="font-medium text-eagle-text">{name}</span>
        </div>
      ),
    },
    {
      title: '会话 JTI',
      dataIndex: 'tokenId',
      render: (id: string) => <CopyableText value={id} maxWidthClassName="max-w-44" />,
    },
    {
      title: '客户端 IP',
      dataIndex: 'ip',
      render: (ip: string) => <CopyableText value={ip} />,
    },
    {
      title: '终端环境',
      key: 'env',
      render: (_, r) => (
        <Tag className="m-0">
          {r.os} / {r.browser}
        </Tag>
      ),
    },
    {
      title: '登录时间',
      dataIndex: 'loginTime',
      width: 168,
      render: (val: string) => (
        <span className="eagle-tabular-nums text-xs text-eagle-muted">{val}</span>
      ),
    },
    {
      title: '最近活跃',
      dataIndex: 'lastActiveTime',
      width: 168,
      render: (val: string) => (
        <span className="eagle-tabular-nums text-xs text-eagle-muted">{val}</span>
      ),
    },
    {
      title: '操作',
      key: 'action',
      width: 120,
      fixed: 'end',
      render: (_, record) => (
        <AuthGuard roles={['admin', 'super_admin']}>
          <RowActions
            items={[
              {
                key: 'kick',
                label: '强制下线',
                danger: true,
                icon: <DisconnectOutlined />,
                loading: kickMutation.isPending,
                confirm: {
                  title: '确认强制下线该会话？',
                  description: '服务端将立即撤销此 JWT JTI，目标用户需重新登录。',
                },
                onClick: () => kickMutation.mutate(record.tokenId),
              },
            ]}
          />
        </AuthGuard>
      ),
    },
  ];

  return (
    <PageContainer
      title="在线会话管理"
      subtitle={`当前在线会话总数：${query.data?.totalCount ?? 0} · 对接 GET/DELETE /system/monitor/online-users`}
      badge="MF 2.0 远程可拆分模块 ops_remote"
    >
      <QueryState error={query.error} onRetry={() => void query.refetch()}>
        <div className="overflow-hidden rounded-xl border border-eagle-border bg-eagle-panel">
          <div className="flex flex-wrap items-center justify-between gap-2 border-b border-eagle-border-subtle px-4 py-3">
            <span className="eagle-tabular-nums text-xs font-medium text-eagle-text">
              共 {query.data?.totalCount ?? 0} 个活跃会话
            </span>
            <Button
              size="small"
              icon={<ReloadOutlined />}
              onClick={() => void query.refetch()}
              loading={query.isFetching}
            >
              刷新会话
            </Button>
          </div>
          <div className="px-4 py-3">
            <Table<OnlineUserResponse>
              rowKey="tokenId"
              loading={query.isLoading}
              columns={columns}
              dataSource={query.data?.users ?? []}
              scroll={{ x: 'max-content' }}
              pagination={{ pageSize: 10, showTotal: (total) => `共 ${total} 条` }}
            />
          </div>
        </div>
      </QueryState>
    </PageContainer>
  );
}
