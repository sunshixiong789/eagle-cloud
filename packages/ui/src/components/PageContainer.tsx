import { Tag } from 'antd';
import type { ReactNode } from 'react';

export interface PageContainerProps {
  title: string;
  subtitle?: string;
  badge?: string;
  extra?: ReactNode;
  children: ReactNode;
}

export function PageContainer({ title, subtitle, badge, extra, children }: PageContainerProps) {
  return (
    <div className="eagle-page-shell flex flex-col gap-4">
      <header className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-eagle-border bg-eagle-panel px-5 py-4">
        <div className="flex min-w-0 flex-col gap-1">
          <div className="flex flex-wrap items-center gap-2.5">
            <h1 className="m-0 text-lg font-semibold leading-6 tracking-tight text-eagle-text">
              {title}
            </h1>
            {badge ? (
              <Tag color="blue" className="m-0 font-normal">
                {badge}
              </Tag>
            ) : null}
          </div>
          {subtitle ? <p className="m-0 text-xs leading-5 text-eagle-muted">{subtitle}</p> : null}
        </div>
        {extra ? <div className="flex shrink-0 flex-wrap items-center gap-2">{extra}</div> : null}
      </header>
      <div className="flex flex-col gap-4">{children}</div>
    </div>
  );
}
