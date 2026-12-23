import { useThemeStore } from '@eagle/core';
import { Typography } from 'antd';
import { useEffect, useRef, useState } from 'react';

export interface GptVisBlockProps {
  /** 支持 GPT-Vis Markdown DSL（以 `vis <type>` 开头）或 JSON 配置字符串 */
  source: string;
  height?: number;
}

function isVisSyntaxText(text: string): boolean {
  return /^vis\s+[a-z-]+/i.test(text.trim());
}

function tryParseVisInput(source: string): string | Record<string, unknown> | null {
  const trimmed = source.trim();
  if (!trimmed) {
    return null;
  }
  if (isVisSyntaxText(trimmed)) {
    return trimmed;
  }
  if (trimmed.startsWith('{') && trimmed.endsWith('}')) {
    try {
      const parsed = JSON.parse(trimmed) as Record<string, unknown>;
      if (typeof parsed.type === 'string') {
        return parsed;
      }
    } catch {
      return null;
    }
  }
  return null;
}

/**
 * 基于 `@antv/gpt-vis` 的 AI 流式容错图表渲染块：
 * - 按需异步加载 `@antv/gpt-vis`（零首屏体积负担、兼容 Node/Vitest 测试环境）
 * - 自动跟随 `useThemeStore` 切换浅色 / 暗黑主题
 * - 对大模型流式输出过程中的半截语法自动静默容错，等待数据完整后平滑渲染
 */
export function GptVisBlock({ source, height = 240 }: GptVisBlockProps) {
  const containerRef = useRef<HTMLDivElement | null>(null);
  const resolvedTheme = useThemeStore((s) => s.resolved);
  const [renderError, setRenderError] = useState<string | null>(null);

  useEffect(() => {
    const container = containerRef.current;
    if (!container) {
      return;
    }

    const parsed = tryParseVisInput(source);
    if (!parsed) {
      return;
    }

    let cancelled = false;
    let instance: {
      render: (cfg: string | Record<string, unknown>) => void;
      destroy: () => void;
    } | null = null;

    void (async () => {
      try {
        setRenderError(null);
        const { GPTVis } = await import('@antv/gpt-vis');
        if (cancelled) {
          return;
        }
        instance = new GPTVis({
          container,
          width: Math.max(container.clientWidth || 340, 280),
          height,
          theme: resolvedTheme === 'dark' ? 'dark' : 'default',
        });
        instance.render(parsed);
      } catch (err) {
        if (!cancelled) {
          setRenderError(err instanceof Error ? err.message : '图表流式解析中...');
        }
      }
    })();

    return () => {
      cancelled = true;
      try {
        instance?.destroy();
      } catch {
        // ignore destroy error on partial spec
      }
    };
  }, [source, height, resolvedTheme]);

  return (
    <div className="my-2 overflow-hidden rounded-lg border border-eagle-border bg-eagle-panel p-2">
      <div ref={containerRef} style={{ width: '100%', minHeight: height }} />
      {renderError ? (
        <Typography.Text type="secondary" className="block px-1 pt-1 text-xs">
          {renderError}
        </Typography.Text>
      ) : null}
    </div>
  );
}
