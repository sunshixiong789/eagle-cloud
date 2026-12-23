import { ReloadOutlined, SearchOutlined } from '@ant-design/icons';
import { Button, Space } from 'antd';
import type { FormEvent, ReactNode } from 'react';

export interface FilterBarProps {
  /** 筛选表单控件区（推荐使用 Input / Select / DatePicker 等） */
  children: ReactNode;
  /** 触发查询（同时绑定表单回车提交） */
  onSearch?: () => void;
  /** 重置筛选条件 */
  onReset?: () => void;
  /** 查询按钮加载态 */
  loading?: boolean;
  /** 是否有已激活筛选条件（高亮/启用重置提示） */
  hasActiveFilters?: boolean;
  /** 查询按钮文案，默认“查询” */
  searchText?: string;
  /** 重置按钮文案，默认“重置” */
  resetText?: string;
  /** 右侧附加扩展操作区 */
  extra?: ReactNode;
  className?: string;
}

/**
 * 中台标准查询筛选栏（对齐 DESIGN.md 骨架 B）：
 * - 独立于 PageContainer.extra，避免检索控件挤占页头主操作区
 * - 原生 `<form>` 包裹，任意输入框回车即可触发查询
 */
export function FilterBar({
  children,
  onSearch,
  onReset,
  loading = false,
  hasActiveFilters = false,
  searchText = '查询',
  resetText = '重置',
  extra,
  className = '',
}: FilterBarProps) {
  const handleSubmit = (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    onSearch?.();
  };

  return (
    <form
      onSubmit={handleSubmit}
      className={`rounded-xl border border-eagle-border bg-eagle-panel px-4 py-3.5 ${className}`}
    >
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="flex min-w-0 flex-1 flex-wrap items-center gap-2.5">{children}</div>
        <div className="flex shrink-0 flex-wrap items-center gap-2">
          {extra}
          <Space size={8}>
            {onReset ? (
              <Button
                htmlType="button"
                icon={<ReloadOutlined />}
                onClick={onReset}
                disabled={loading && !hasActiveFilters}
              >
                {resetText}
              </Button>
            ) : null}
            {onSearch ? (
              <Button type="primary" htmlType="submit" icon={<SearchOutlined />} loading={loading}>
                {searchText}
              </Button>
            ) : null}
          </Space>
        </div>
      </div>
    </form>
  );
}
