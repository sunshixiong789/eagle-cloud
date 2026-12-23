import { useChat } from '@ai-sdk/react';
import {
  CheckOutlined,
  CloseOutlined,
  DeleteOutlined,
  RobotOutlined,
  SendOutlined,
  StopOutlined,
  ThunderboltOutlined,
} from '@ant-design/icons';
import { useAuthStore, useLocaleStore } from '@eagle/core';
import {
  Alert,
  App as AntdApp,
  Badge,
  Button,
  Card,
  Collapse,
  Drawer,
  Empty,
  Input,
  Space,
  Tag,
  Tooltip,
  Typography,
} from 'antd';
import { useCallback, useEffect, useMemo, useState } from 'react';
import { useAiRegistryStore } from '../registry/ai-registry';
import { useAiTenantIsolationGuard, useTenantScopedSessionId } from '../session/tenant-session';
import { createEagleChatTransport } from '../transport/eagle-transport';
import { AiMessageContent } from './AiMessageContent';

export interface EagleCopilotDrawerProps {
  /** 可自定义 AI 流式接口路径，默认读取运行期配置 aiEndpoint */
  endpoint?: string;
}

/**
 * 全局 AI Copilot 助手抽屉（支持 Cmd/Ctrl+K 快捷唤起）：
 * - 按 (userId, tenantId) 物理隔离会话，切租户自动切换并重置流
 * - 实时透视当前页面注册的只读 aiContext 与可用受控 aiTools
 * - 对 write 类前端动作渲染人工确认卡片（Human-in-the-loop）
 * - 支持流式 Markdown、思维链（Reasoning）折叠与 `@antv/gpt-vis` 容错图表渲染
 */
export function EagleCopilotDrawer({ endpoint }: EagleCopilotDrawerProps) {
  const { message } = AntdApp.useApp();
  const [open, setOpen] = useState(false);
  const [input, setInput] = useState('');

  const tenantId = useAuthStore((s) => s.user?.tenantId ?? 'default');
  const t = useLocaleStore((s) => s.t);
  const sessionId = useTenantScopedSessionId();

  const contextsMap = useAiRegistryStore((s) => s.contexts);
  const pendingApprovals = useAiRegistryStore((s) => s.pendingApprovals);
  const approvePendingTool = useAiRegistryStore((s) => s.approvePendingTool);
  const rejectPendingTool = useAiRegistryStore((s) => s.rejectPendingTool);
  const listAuthorizedTools = useAiRegistryStore((s) => s.listAuthorizedTools);
  const toolsMap = useAiRegistryStore((s) => s.tools);

  const activeContexts = useMemo(() => Object.values(contextsMap), [contextsMap]);
  const availableTools = useMemo(() => {
    void toolsMap;
    return listAuthorizedTools();
  }, [listAuthorizedTools, toolsMap]);

  const transport = useMemo(() => createEagleChatTransport({ api: endpoint }), [endpoint]);

  const { messages, sendMessage, stop, status, error, setMessages, clearError } = useChat({
    id: sessionId,
    transport,
  });

  const handleContextReset = useCallback(() => {
    stop();
    setMessages([]);
    clearError();
  }, [stop, setMessages, clearError]);

  useAiTenantIsolationGuard(handleContextReset);

  // Cmd/Ctrl + K 快捷唤起全局 Copilot
  useEffect(() => {
    const onKeyDown = (event: KeyboardEvent) => {
      if ((event.metaKey || event.ctrlKey) && event.key.toLowerCase() === 'k') {
        event.preventDefault();
        setOpen((prev) => !prev);
      }
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, []);

  const isBusy = status === 'submitted' || status === 'streaming';

  const handleSend = (preset?: string) => {
    const text = (preset ?? input).trim();
    if (!text || isBusy) {
      return;
    }
    void sendMessage({ text });
    if (!preset) {
      setInput('');
    }
  };

  return (
    <>
      <Tooltip title={t('app.ai.shortcutHint', { shortcut: '⌘K / Ctrl+K' })}>
        <Badge count={pendingApprovals.length} size="small">
          <Button
            type="text"
            size="small"
            icon={<RobotOutlined />}
            data-testid="eagle-ai-trigger"
            onClick={() => setOpen(true)}
          >
            {t('app.ai.copilot', 'AI 助手')}
          </Button>
        </Badge>
      </Tooltip>

      <Drawer
        title={
          <Space size={8}>
            <RobotOutlined />
            <span>Eagle AI Copilot</span>
            <Tag color="blue">{tenantId}</Tag>
          </Space>
        }
        open={open}
        onClose={() => setOpen(false)}
        size="large"
        extra={
          <Space size={4}>
            <Tooltip title="清空当前租户会话">
              <Button
                type="text"
                size="small"
                icon={<DeleteOutlined />}
                onClick={() => {
                  stop();
                  setMessages([]);
                  clearError();
                }}
              />
            </Tooltip>
          </Space>
        }
      >
        <div className="flex h-full flex-col gap-3">
          {/* 当前页面上下文与可用受控工具感知条 */}
          <div className="rounded-lg border border-eagle-border bg-eagle-surface px-3 py-2 text-xs">
            <div className="flex flex-wrap items-center gap-1.5">
              <Typography.Text type="secondary">页面上下文：</Typography.Text>
              {activeContexts.length > 0 ? (
                activeContexts.map((ctx) => (
                  <Tag key={ctx.id} color="processing">
                    {ctx.title}
                  </Tag>
                ))
              ) : (
                <Tag>通用中台上下文</Tag>
              )}
              <Typography.Text type="secondary" className="ml-2">
                受控工具：{availableTools.length} 个
              </Typography.Text>
            </div>
          </div>

          {/* 写操作人工确认卡片（Human-in-the-loop） */}
          {pendingApprovals.length > 0 ? (
            <div className="flex flex-col gap-2">
              {pendingApprovals.map((approval) => (
                <Card
                  key={approval.id}
                  size="small"
                  className="border-amber-400/60"
                  title={
                    <Space size={6}>
                      <ThunderboltOutlined className="text-amber-500" />
                      <span>待人工确认写操作：{approval.toolTitle}</span>
                    </Space>
                  }
                >
                  <Typography.Paragraph className="!mb-2 text-xs" type="secondary">
                    {approval.description}
                  </Typography.Paragraph>
                  <pre className="mb-2 max-h-24 overflow-auto rounded bg-black/5 p-2 text-xs dark:bg-white/10">
                    {JSON.stringify(approval.input, null, 2)}
                  </pre>
                  <Space>
                    <Button
                      size="small"
                      type="primary"
                      icon={<CheckOutlined />}
                      onClick={async () => {
                        try {
                          await approvePendingTool(approval.id);
                          void message.success(`已确认执行「${approval.toolTitle}」`);
                        } catch (err) {
                          void message.error(err instanceof Error ? err.message : String(err));
                        }
                      }}
                    >
                      确认执行
                    </Button>
                    <Button
                      size="small"
                      danger
                      icon={<CloseOutlined />}
                      onClick={() => {
                        rejectPendingTool(approval.id);
                        void message.info(`已取消「${approval.toolTitle}」`);
                      }}
                    >
                      拒绝
                    </Button>
                  </Space>
                </Card>
              ))}
            </div>
          ) : null}

          {error ? (
            <Alert
              type="error"
              showIcon
              closable={{ onClose: clearError }}
              title="AI 服务响应异常"
              description={error.message}
            />
          ) : null}

          {/* 消息流区域 */}
          <div className="flex-1 space-y-3 overflow-y-auto pr-1">
            {messages.length === 0 ? (
              <div className="flex h-full flex-col items-center justify-center gap-4 py-8">
                <Empty description="输入问题或选择下方快捷指令开始对话（会话按租户严格隔离）" />
                <Space wrap className="justify-center">
                  <Button
                    size="small"
                    onClick={() => handleSend('分析当前租户近7日登录活跃趋势并生成可视化图表')}
                  >
                    分析当前租户趋势并画图
                  </Button>
                  <Button
                    size="small"
                    onClick={() => handleSend('总结当前页面上下文与可执行受控动作')}
                  >
                    查看当前页面上下文
                  </Button>
                </Space>
              </div>
            ) : (
              messages.map((msg) => {
                const isUser = msg.role === 'user';
                const reasoningParts = msg.parts.filter((p) => p.type === 'reasoning');
                const textParts = msg.parts.filter((p) => p.type === 'text');

                return (
                  <div
                    key={msg.id}
                    className={`flex flex-col ${isUser ? 'items-end' : 'items-start'}`}
                  >
                    <div
                      className={`max-w-[90%] rounded-xl text-sm ${
                        isUser
                          ? 'w-fit bg-eagle-brand px-3.5 py-2 text-white'
                          : 'w-full border border-eagle-border bg-eagle-panel px-3.5 py-2.5'
                      }`}
                    >
                      {reasoningParts.length > 0 ? (
                        <Collapse
                          size="small"
                          ghost
                          className="mb-1"
                          items={[
                            {
                              key: 'reasoning',
                              label: (
                                <Typography.Text type="secondary" className="text-xs">
                                  思考过程
                                </Typography.Text>
                              ),
                              children: (
                                <Typography.Paragraph
                                  className="!mb-0 whitespace-pre-wrap text-xs"
                                  type="secondary"
                                >
                                  {reasoningParts
                                    .map((p) => ('text' in p ? p.text : ''))
                                    .join('\n')}
                                </Typography.Paragraph>
                              ),
                            },
                          ]}
                        />
                      ) : null}

                      {isUser ? (
                        <div className="whitespace-pre-wrap">
                          {textParts.map((p) => ('text' in p ? p.text : '')).join('')}
                        </div>
                      ) : (
                        <AiMessageContent
                          text={textParts.map((p) => ('text' in p ? p.text : '')).join('')}
                        />
                      )}
                    </div>
                  </div>
                );
              })
            )}
          </div>

          {/* 输入栏 */}
          <div className="border-t border-eagle-border pt-3">
            <div className="flex gap-2">
              <Input.TextArea
                value={input}
                onChange={(e) => setInput(e.target.value)}
                autoSize={{ minRows: 1, maxRows: 4 }}
                placeholder="向 Eagle Copilot 提问（Enter 发送，Shift+Enter 换行）"
                data-testid="eagle-ai-input"
                onPressEnter={(e) => {
                  if (!e.shiftKey) {
                    e.preventDefault();
                    handleSend();
                  }
                }}
              />
              {isBusy ? (
                <Button danger icon={<StopOutlined />} onClick={() => stop()}>
                  停止
                </Button>
              ) : (
                <Button
                  type="primary"
                  icon={<SendOutlined />}
                  data-testid="eagle-ai-send"
                  disabled={!input.trim()}
                  onClick={() => handleSend()}
                >
                  发送
                </Button>
              )}
            </div>
          </div>
        </div>
      </Drawer>
    </>
  );
}
