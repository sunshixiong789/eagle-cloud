import type { ReactNode } from 'react';

export type StatusTone = 'success' | 'warning' | 'danger' | 'info' | 'neutral';

export interface StatusBadgeProps {
  tone: StatusTone;
  label: ReactNode;
  /** pill: 轻语义底色胶囊（推荐）；dot: 无背景圆点文本 */
  variant?: 'pill' | 'dot';
  /** 开启轻量呼吸动效（用于在线/运行中状态） */
  pulse?: boolean;
  className?: string;
}

const TONE_DOT_CLASS: Record<StatusTone, string> = {
  success: 'bg-eagle-success',
  warning: 'bg-eagle-warning',
  danger: 'bg-eagle-danger',
  info: 'bg-eagle-info',
  neutral: 'bg-eagle-muted',
};

const TONE_TEXT_CLASS: Record<StatusTone, string> = {
  success: 'text-eagle-success',
  warning: 'text-eagle-warning',
  danger: 'text-eagle-danger',
  info: 'text-eagle-info',
  neutral: 'text-eagle-muted',
};

const TONE_PILL_STYLE: Record<StatusTone, string> = {
  success: 'border-eagle-success/25 bg-eagle-success/10 text-eagle-success',
  warning: 'border-eagle-warning/25 bg-eagle-warning/10 text-eagle-warning',
  danger: 'border-eagle-danger/25 bg-eagle-danger/10 text-eagle-danger',
  info: 'border-eagle-info/25 bg-eagle-info/10 text-eagle-info',
  neutral: 'border-eagle-border bg-eagle-subtle text-eagle-muted',
};

/**
 * 全站统一业务状态徽标（对齐 DESIGN.md 语义色规范）：
 * 统一表格状态列、卡片标签与运行态指示，杜绝各页面手写零散色值。
 */
export function StatusBadge({
  tone,
  label,
  variant = 'pill',
  pulse = false,
  className = '',
}: StatusBadgeProps) {
  const dot = (
    <span className="relative inline-flex h-1.5 w-1.5 shrink-0">
      {pulse ? (
        <span
          className={`absolute inline-flex h-full w-full animate-ping rounded-full opacity-60 motion-reduce:hidden ${TONE_DOT_CLASS[tone]}`}
        />
      ) : null}
      <span className={`relative inline-flex h-1.5 w-1.5 rounded-full ${TONE_DOT_CLASS[tone]}`} />
    </span>
  );

  if (variant === 'dot') {
    return (
      <span
        className={`inline-flex shrink-0 items-center gap-1.5 whitespace-nowrap text-xs font-medium ${TONE_TEXT_CLASS[tone]} ${className}`}
      >
        {dot}
        <span>{label}</span>
      </span>
    );
  }

  return (
    <span
      className={`inline-flex shrink-0 items-center gap-1.5 whitespace-nowrap rounded-md border px-2 py-0.5 text-xs font-medium leading-5 ${TONE_PILL_STYLE[tone]} ${className}`}
    >
      {dot}
      <span>{label}</span>
    </span>
  );
}
