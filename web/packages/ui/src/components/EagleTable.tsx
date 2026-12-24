import { fromSpringPage, type SpringPage } from '@eagle/core';
import { Table, type TableProps } from 'antd';
import type { ReactNode } from 'react';

export interface EagleTableProps<T extends object>
  extends Omit<TableProps<T>, 'dataSource' | 'pagination'> {
  pageData?: SpringPage<T>;
  onPageChange?: (current: number, pageSize: number) => void;
  /** 表格上方工具栏左侧内容（如统计/批量操作） */
  toolbarLeft?: ReactNode;
  /** 表格上方工具栏右侧内容（如刷新/导出/密度按钮） */
  toolbarRight?: ReactNode;
  /** 是否自动使用标准圆角边框面板包裹（启用 toolbar 时自动为 true） */
  panel?: boolean;
}

/**
 * 中台标准表格组件：
 * - 自动完成 Spring Data 0-based Page<T> 与 Ant Design v6 1-based 分页器的双向换算
 * - 支持统一顶部工具栏与圆角边框面板，保证全站列表页视觉强一致
 */
export function EagleTable<T extends object>({
  pageData,
  onPageChange,
  scroll,
  toolbarLeft,
  toolbarRight,
  panel = false,
  ...rest
}: EagleTableProps<T>) {
  const adapted = pageData ? fromSpringPage(pageData) : undefined;
  const hasToolbar = Boolean(toolbarLeft || toolbarRight);
  const wrapInPanel = panel || hasToolbar;

  const tableNode = (
    <Table<T>
      {...rest}
      dataSource={adapted?.items ?? []}
      scroll={scroll ?? { x: 'max-content' }}
      pagination={
        adapted
          ? {
              current: adapted.pagination.current,
              pageSize: adapted.pagination.pageSize,
              total: adapted.pagination.total,
              showSizeChanger: true,
              showQuickJumper: true,
              showTotal: (total) => `共 ${total} 条`,
              onChange: (page, pageSize) => onPageChange?.(page, pageSize),
            }
          : false
      }
    />
  );

  if (!wrapInPanel) {
    return tableNode;
  }

  return (
    <div className="overflow-hidden rounded-xl border border-eagle-border bg-eagle-panel">
      {hasToolbar ? (
        <div className="flex flex-wrap items-center justify-between gap-2 border-b border-eagle-border-subtle px-4 py-3">
          <div className="flex min-w-0 items-center gap-2 text-xs text-eagle-muted">
            {toolbarLeft}
          </div>
          <div className="flex shrink-0 items-center gap-2">{toolbarRight}</div>
        </div>
      ) : null}
      <div className="px-4 py-3">{tableNode}</div>
    </div>
  );
}
