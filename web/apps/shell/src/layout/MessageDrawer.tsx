import { BellOutlined, CheckOutlined } from '@ant-design/icons';
import { messageApi } from '@eagle/api-sdk';
import {
  EagleStompClient,
  eagleEventBus,
  getValidAccessToken,
  type RealtimeStatus,
  useAuthStore,
  useLocaleStore,
} from '@eagle/core';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Badge, Button, Drawer, Empty, Space, Tag, Typography } from 'antd';
import { useEffect, useState } from 'react';

export function MessageDrawer() {
  const t = useLocaleStore((s) => s.t);
  const queryClient = useQueryClient();
  const [open, setOpen] = useState(false);
  const [wsStatus, setWsStatus] = useState<RealtimeStatus>('disconnected');
  const authenticated = useAuthStore((s) => s.authenticated);
  const mockMode = useAuthStore((s) => s.mockMode);
  const tenantId = useAuthStore((s) => s.user?.tenantId ?? null);

  const unreadQuery = useQuery({
    queryKey: ['shell', 'messages', 'unread', tenantId, mockMode],
    queryFn: ({ signal }) => messageApi.unreadCount(signal),
    enabled: authenticated,
  });

  const listQuery = useQuery({
    queryKey: ['shell', 'messages', 'list', tenantId, mockMode],
    queryFn: ({ signal }) => messageApi.list({ page: 0, size: 20 }, signal),
    enabled: authenticated && open,
  });

  const markReadMutation = useMutation({
    mutationFn: (id: number) => messageApi.markRead(id),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: ['shell', 'messages'] });
    },
  });

  const markAllMutation = useMutation({
    mutationFn: () => messageApi.markAllRead(),
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: ['shell', 'messages'] });
    },
  });

  useEffect(() => {
    if (!authenticated || mockMode) {
      setWsStatus('disconnected');
      return;
    }

    const stomp = new EagleStompClient({
      endpoint: '/system/ws-stomp',
      getAccessToken: () => getValidAccessToken(),
      tenantId,
      onStatusChange: setWsStatus,
      onMessage: (evt) => {
        eagleEventBus.emit('message:received', {
          title: '实时推送',
          content: evt.body,
          destination: evt.destination,
        });
        void queryClient.invalidateQueries({ queryKey: ['shell', 'messages'] });
      },
    });
    stomp.connect();
    return () => stomp.disconnect();
  }, [authenticated, mockMode, tenantId, queryClient]);

  const messages = listQuery.data?.content ?? [];
  const unreadCount = unreadQuery.data?.count ?? 0;

  return (
    <>
      <Badge count={unreadCount} size="small">
        <Button
          type="text"
          aria-label={t('app.messages.title')}
          icon={<BellOutlined />}
          onClick={() => setOpen(true)}
        />
      </Badge>

      <Drawer
        title={
          <Space>
            <span>{t('app.messages.title')}</span>
            <Tag color={wsStatus === 'connected' ? 'success' : 'default'}>
              {mockMode ? 'Mock' : `STOMP: ${wsStatus}`}
            </Tag>
          </Space>
        }
        open={open}
        onClose={() => setOpen(false)}
        extra={
          <Button
            size="small"
            icon={<CheckOutlined />}
            disabled={unreadCount === 0}
            loading={markAllMutation.isPending}
            onClick={() => markAllMutation.mutate()}
          >
            {t('app.messages.markAllRead')}
          </Button>
        }
      >
        {messages.length === 0 ? (
          <Empty description={t('app.messages.empty')} />
        ) : (
          <div className="flex flex-col gap-3">
            {messages.map((item) => (
              <div
                key={item.id}
                className={`rounded-lg border p-3.5 transition-colors ${
                  item.isRead
                    ? 'border-eagle-border opacity-70'
                    : 'border-eagle-brand/40 bg-eagle-brand/5'
                }`}
              >
                <div className="mb-1 flex items-center justify-between gap-2">
                  <Space size={6}>
                    <Tag color={item.category === 'ANNOUNCEMENT' ? 'blue' : 'default'}>
                      {item.category}
                    </Tag>
                    <Typography.Text strong>{item.title}</Typography.Text>
                  </Space>
                  {!item.isRead ? (
                    <Button
                      size="small"
                      type="link"
                      onClick={() => markReadMutation.mutate(item.id)}
                    >
                      标为已读
                    </Button>
                  ) : null}
                </div>
                <Typography.Paragraph className="!mb-1 text-sm" type="secondary">
                  {item.content}
                </Typography.Paragraph>
                <Typography.Text type="secondary" className="font-mono text-xs">
                  {item.createTime}
                </Typography.Text>
              </div>
            ))}
          </div>
        )}
      </Drawer>
    </>
  );
}
