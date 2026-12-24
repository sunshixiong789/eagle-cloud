import { ReloadOutlined } from '@ant-design/icons';
import { Alert, Button, Empty, Skeleton, Space } from 'antd';
import type { ReactNode } from 'react';
import { formatApiError } from '../utils/error-feedback';
import { CopyableText } from './CopyableText';

export interface QueryStateProps {
  /** 是否处于首次加载中 */
  loading?: boolean;
  /** 异常对象（自动通过 formatApiError 提取友好提示与 traceId） */
  error?: unknown;
  /** 数据是否为空 */
  empty?: boolean;
  /** 错误重试回调 */
  onRetry?: () => void;
  /** 自定义骨架屏 */
  skeleton?: ReactNode;
  /** 默认骨架屏行数 */
  skeletonRows?: number;
  /** 空态描述文案 */
  emptyDescription?: ReactNode;
  /** 空态操作按钮 */
  emptyAction?: ReactNode;
  children: ReactNode;
}

/**
 * 统一异步数据区块状态容器（加载骨架屏 → 错误含可复制 traceId 与重试 → 空态 → 正常内容）。
 */
export function QueryState({
  loading = false,
  error,
  empty = false,
  onRetry,
  skeleton,
  skeletonRows = 4,
  emptyDescription = '暂无数据',
  emptyAction,
  children,
}: QueryStateProps) {
  if (loading) {
    if (skeleton) {
      return <>{skeleton}</>;
    }
    return (
      <div className="rounded-xl border border-eagle-border bg-eagle-panel p-5">
        <Skeleton active paragraph={{ rows: skeletonRows }} />
      </div>
    );
  }

  if (error) {
    const formatted = formatApiError(error);
    return (
      <Alert
        type="error"
        showIcon
        title={formatted.title}
        description={
          <Space orientation="vertical" size={6} className="w-full">
            <span>{formatted.description}</span>
            {formatted.traceId ? (
              <div className="flex items-center gap-1.5 text-xs">
                <span className="text-eagle-muted">traceId:</span>
                <CopyableText value={formatted.traceId} copiedMessage="已复制 traceId" />
              </div>
            ) : null}
          </Space>
        }
        action={
          onRetry ? (
            <Button size="small" icon={<ReloadOutlined />} onClick={onRetry}>
              重试
            </Button>
          ) : undefined
        }
      />
    );
  }

  if (empty) {
    return (
      <div className="flex flex-col items-center justify-center rounded-xl border border-eagle-border bg-eagle-panel px-6 py-10">
        <Empty description={emptyDescription}>{emptyAction}</Empty>
      </div>
    );
  }

  return <>{children}</>;
}
