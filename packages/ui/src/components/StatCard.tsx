import { ArrowDownOutlined, ArrowUpOutlined, MinusOutlined } from '@ant-design/icons';
import { Skeleton } from 'antd';
import type { ReactNode } from 'react';

export type StatTrendDirection = 'up' | 'down' | 'flat';
export type StatTrendSentiment = 'positive' | 'negative' | 'neutral';

export interface StatCardTrend {
  /** 展示的变动文案，如 "12.4%" 或 "+18" */
  value: string;
  direction?: StatTrendDirection;
  /** 语义着色：正向用 eagle-success、负向用 eagle-danger、中性用 eagle-muted */
  sentiment?: StatTrendSentiment;
  /** 对比说明，如 "较昨日" */
  label?: string;
}

export interface StatCardProps {
  title: string;
  value: ReactNode;
  /** 数值单位后缀，如 "人" / "次" */
  unit?: string;
  /** 右上角图标 */
  icon?: ReactNode;
  /** 指标趋势 */
  trend?: StatCardTrend;
  /** 标题行右侧扩展（如 StatusBadge） */
  extra?: ReactNode;
  /** 底部补充元数据 */
  footer?: ReactNode;
  /** 骨架屏加载态（与内容态保持接近高度，避免布局抖动） */
  loading?: boolean;
  className?: string;
}

const SENTIMENT_CLASS: Record<StatTrendSentiment, string> = {
  positive: 'text-eagle-success',
  negative: 'text-eagle-danger',
  neutral: 'text-eagle-muted',
};

/**
 * 中台标准 KPI 指标卡（对齐 DESIGN.md 骨架 A）：
 * - 全语义 Token 着色，天然适配浅/深色与紧凑密度
 * - 数值默认开启 `tabular-nums` 等宽对齐，网格内自动等高（`h-full`）
 */
export function StatCard({
  title,
  value,
  unit,
  icon,
  trend,
  extra,
  footer,
  loading = false,
  className = '',
}: StatCardProps) {
  const trendSentiment: StatTrendSentiment =
    trend?.sentiment ??
    (trend?.direction === 'up' ? 'positive' : trend?.direction === 'down' ? 'negative' : 'neutral');

  return (
    <section
      className={`flex h-full flex-col justify-between gap-3 rounded-xl border border-eagle-border bg-eagle-panel p-4 transition-colors ${className}`}
    >
      {loading ? (
        <Skeleton active title={{ width: '48%' }} paragraph={{ rows: 2, width: ['72%', '56%'] }} />
      ) : (
        <>
          <div className="flex items-start justify-between gap-3">
            <span className="text-[13px] font-medium text-eagle-muted">{title}</span>
            {icon ? (
              <span className="flex h-8 w-8 shrink-0 items-center justify-center rounded-lg bg-eagle-subtle text-base text-eagle-brand">
                {icon}
              </span>
            ) : null}
          </div>

          <div className="flex flex-wrap items-baseline justify-between gap-2">
            <div className="flex min-w-0 items-baseline gap-1.5">
              <span className="eagle-tabular-nums truncate text-[26px] font-semibold leading-8 tracking-tight text-eagle-text">
                {value}
              </span>
              {unit ? <span className="text-xs font-normal text-eagle-muted">{unit}</span> : null}
            </div>
            {extra ? <div className="shrink-0">{extra}</div> : null}
          </div>

          {trend || footer ? (
            <div className="flex flex-wrap items-center justify-between gap-2 border-t border-eagle-border-subtle pt-2.5 text-xs">
              {trend ? (
                <span
                  className={`eagle-tabular-nums inline-flex items-center gap-1 font-medium ${SENTIMENT_CLASS[trendSentiment]}`}
                >
                  {trend.direction === 'up' ? (
                    <ArrowUpOutlined className="text-[10px]" />
                  ) : trend.direction === 'down' ? (
                    <ArrowDownOutlined className="text-[10px]" />
                  ) : trend.direction === 'flat' ? (
                    <MinusOutlined className="text-[10px]" />
                  ) : null}
                  <span>{trend.value}</span>
                  {trend.label ? (
                    <span className="font-normal text-eagle-muted">{trend.label}</span>
                  ) : null}
                </span>
              ) : (
                <span />
              )}
              {footer ? <div className="text-eagle-muted">{footer}</div> : null}
            </div>
          ) : null}
        </>
      )}
    </section>
  );
}
