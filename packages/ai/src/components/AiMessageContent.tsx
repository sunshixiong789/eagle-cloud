import { lazy, Suspense } from 'react';

const AiMarkdownRenderer = lazy(() =>
  import('./AiMarkdownRenderer').then((m) => ({ default: m.AiMarkdownRenderer })),
);

export interface AiMessageContentProps {
  text: string;
}

/**
 * AI 消息富文本渲染器：
 * - 按需异步加载 `react-markdown` + `remark-gfm` 与 `@antv/gpt-vis` 图表块
 * - 流式渲染期间在未完成加载时回退为纯文本，避免闪烁
 */
export function AiMessageContent({ text }: AiMessageContentProps) {
  return (
    <Suspense fallback={<div className="whitespace-pre-wrap text-sm">{text}</div>}>
      <AiMarkdownRenderer text={text} />
    </Suspense>
  );
}
