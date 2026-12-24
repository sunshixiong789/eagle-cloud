import { RobotOutlined } from '@ant-design/icons';
import { useLocaleStore } from '@eagle/core';
import { Badge, Button, Tooltip } from 'antd';
import { lazy, Suspense, useEffect, useState } from 'react';
import { useAiRegistryStore } from '../registry/ai-registry';

const EagleCopilotPanel = lazy(() =>
  import('./EagleCopilotPanel').then((m) => ({ default: m.EagleCopilotPanel })),
);

export interface EagleCopilotDrawerProps {
  /** 可自定义 AI 流式接口路径，默认读取运行期配置 aiEndpoint */
  endpoint?: string;
}

/**
 * 全局 AI Copilot 助手轻量入口壳（支持 Cmd/Ctrl+K 快捷唤起）：
 * - 初始仅渲染按钮与快捷键监听，零 `@ai-sdk/react` / `react-markdown` 首屏开销
 * - 首次唤起时按需懒加载 EagleCopilotPanel 完整对话抽屉
 */
export function EagleCopilotDrawer({ endpoint }: EagleCopilotDrawerProps) {
  const [open, setOpen] = useState(false);
  const [hasOpened, setHasOpened] = useState(false);
  const t = useLocaleStore((s) => s.t);
  const pendingCount = useAiRegistryStore((s) => s.pendingApprovals.length);

  const openDrawer = () => {
    setHasOpened(true);
    setOpen(true);
  };

  // Cmd/Ctrl + K 快捷唤起全局 Copilot
  useEffect(() => {
    const onKeyDown = (event: KeyboardEvent) => {
      if ((event.metaKey || event.ctrlKey) && event.key.toLowerCase() === 'k') {
        event.preventDefault();
        setHasOpened(true);
        setOpen((prev) => !prev);
      }
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, []);

  return (
    <>
      <Tooltip title={t('app.ai.shortcutHint', { shortcut: '⌘K / Ctrl+K' })}>
        <Badge count={pendingCount} size="small">
          <Button
            type="text"
            size="small"
            icon={<RobotOutlined />}
            data-testid="eagle-ai-trigger"
            onClick={openDrawer}
          >
            {t('app.ai.copilot', 'AI 助手')}
          </Button>
        </Badge>
      </Tooltip>

      {hasOpened ? (
        <Suspense fallback={null}>
          <EagleCopilotPanel open={open} onClose={() => setOpen(false)} endpoint={endpoint} />
        </Suspense>
      ) : null}
    </>
  );
}
