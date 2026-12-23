import Markdown from 'react-markdown';
import remarkGfm from 'remark-gfm';
import { GptVisBlock } from './GptVisBlock';

export interface AiMessageContentProps {
  text: string;
}

function isVisFence(lang: string | undefined, raw: string): boolean {
  if (lang === 'vis' || lang === 'gpt-vis') {
    return true;
  }
  const trimmed = raw.trim();
  if (/^vis\s+[a-z-]+/i.test(trimmed)) {
    return true;
  }
  return lang === 'json' && trimmed.startsWith('{') && trimmed.includes('"type"');
}

/**
 * AI 消息富文本渲染器：
 * - 支持 GFM 表格、列表与代码块
 * - 自动识别 `vis` / `gpt-vis` 代码块（或合法 vis 语法）并委托给 `@antv/gpt-vis` 实时渲染图表
 */
export function AiMessageContent({ text }: AiMessageContentProps) {
  return (
    <div className="prose prose-sm max-w-none dark:prose-invert [&>p]:my-1.5 [&>ul]:my-1.5">
      <Markdown
        remarkPlugins={[remarkGfm]}
        components={{
          code({ className, children }) {
            const raw = String(children).replace(/\n$/, '');
            const lang = /language-([\w-]+)/.exec(className ?? '')?.[1]?.toLowerCase();

            if (isVisFence(lang, raw)) {
              return <GptVisBlock source={raw} />;
            }

            if (lang) {
              return (
                <pre className="my-2 overflow-x-auto rounded-md bg-black/5 p-2.5 text-xs dark:bg-white/10">
                  <code className={className}>{raw}</code>
                </pre>
              );
            }

            return (
              <code className="rounded bg-black/5 px-1 py-0.5 font-mono text-xs dark:bg-white/10">
                {children}
              </code>
            );
          },
        }}
      >
        {text}
      </Markdown>
    </div>
  );
}
