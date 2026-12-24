import { MoreOutlined } from '@ant-design/icons';
import { Button, Dropdown, type MenuProps, Popconfirm, Space } from 'antd';
import type { ReactNode } from 'react';

export interface RowActionItem {
  key: string;
  label: string;
  icon?: ReactNode;
  danger?: boolean;
  disabled?: boolean;
  loading?: boolean;
  /** 设为 true 时不渲染该操作 */
  hidden?: boolean;
  /** 危险或需二次确认的操作提示 */
  confirm?: {
    title: ReactNode;
    description?: ReactNode;
    okText?: string;
    cancelText?: string;
  };
  onClick: () => void;
}

export interface RowActionsProps {
  items: RowActionItem[];
  /** 直接平铺展示的最大操作数，超出部分自动折叠到“更多”菜单（默认 2） */
  maxVisible?: number;
}

/**
 * 中台表格操作列统一组件：
 * - 控制操作列视觉噪音，超出 `maxVisible` 的次级动作自动收纳至下拉菜单
 * - 内置 Popconfirm 二次确认支持，统一链接按钮尺寸与间距
 */
export function RowActions({ items, maxVisible = 2 }: RowActionsProps) {
  const visibleItems = items.filter((item) => !item.hidden);
  if (visibleItems.length === 0) {
    return <span className="text-xs text-eagle-muted">-</span>;
  }

  const inlineItems =
    visibleItems.length <= maxVisible ? visibleItems : visibleItems.slice(0, maxVisible);
  const overflowItems = visibleItems.length <= maxVisible ? [] : visibleItems.slice(maxVisible);

  const dropdownItems: MenuProps['items'] = overflowItems.map((item) => ({
    key: item.key,
    label: item.label,
    icon: item.icon,
    danger: item.danger,
    disabled: item.disabled,
    onClick: () => item.onClick(),
  }));

  return (
    <Space size={4}>
      {inlineItems.map((item) => {
        const btn = (
          <Button
            key={item.key}
            type="link"
            size="small"
            danger={item.danger}
            disabled={item.disabled}
            loading={item.loading}
            icon={item.icon}
            onClick={item.confirm ? undefined : item.onClick}
          >
            {item.label}
          </Button>
        );

        if (item.confirm && !item.disabled) {
          return (
            <Popconfirm
              key={item.key}
              title={item.confirm.title}
              description={item.confirm.description}
              okText={item.confirm.okText}
              cancelText={item.confirm.cancelText}
              onConfirm={item.onClick}
            >
              {btn}
            </Popconfirm>
          );
        }

        return btn;
      })}

      {overflowItems.length > 0 ? (
        <Dropdown menu={{ items: dropdownItems }} trigger={['click']}>
          <Button type="link" size="small" aria-label="更多操作" icon={<MoreOutlined />} />
        </Dropdown>
      ) : null}
    </Space>
  );
}
