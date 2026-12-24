import { Button, Drawer, type DrawerProps, Space, Typography } from 'antd';
import type { ReactNode } from 'react';

export type FormDrawerSize = 'sm' | 'md' | 'lg';

const DRAWER_SIZE_PX: Record<FormDrawerSize, number> = {
  sm: 440,
  md: 560,
  lg: 720,
};

export interface FormDrawerProps
  extends Omit<DrawerProps, 'size' | 'width' | 'footer' | 'destroyOnClose'> {
  /** 预设抽屉宽度：sm(440px) | md(560px) | lg(720px) */
  size?: FormDrawerSize;
  /** 标题下方简短说明 */
  subtitle?: string;
  /** 提交按钮加载态 */
  submitting?: boolean;
  /** 点击主提交按钮 */
  onSubmit?: () => void;
  /** 取消按钮文案，默认“取消” */
  cancelText?: string;
  /** 主提交按钮文案，默认“保存” */
  submitText?: string;
  /** 底部左侧扩展内容 */
  footerExtra?: ReactNode;
  /** 自定义覆盖底部区（设为 null 隐藏默认底部） */
  footer?: ReactNode;
}

/**
 * 中台标准表单抽屉（对齐 DESIGN.md 骨架 D）：
 * - 统一预设宽度、固定吸底操作条与 AntD v6 `destroyOnHidden`
 * - 保持右侧抽屉只出现 1 个 `type="primary"` 主提交按钮
 */
export function FormDrawer({
  title,
  subtitle,
  size = 'md',
  open,
  onClose,
  onSubmit,
  submitting = false,
  cancelText = '取消',
  submitText = '保存',
  footerExtra,
  footer,
  styles,
  children,
  ...rest
}: FormDrawerProps) {
  const renderedTitle = subtitle ? (
    <div className="flex flex-col gap-0.5">
      <span className="text-[15px] font-semibold leading-snug text-eagle-text">{title}</span>
      <Typography.Text type="secondary" className="text-xs font-normal">
        {subtitle}
      </Typography.Text>
    </div>
  ) : (
    title
  );

  const resolvedFooter =
    footer !== undefined ? (
      footer
    ) : (
      <div className="flex items-center justify-between gap-3">
        <div className="min-w-0 text-xs text-eagle-muted">{footerExtra}</div>
        <Space size={8}>
          <Button
            onClick={(e) => {
              onClose?.(e);
            }}
            disabled={submitting}
          >
            {cancelText}
          </Button>
          {onSubmit ? (
            <Button type="primary" loading={submitting} onClick={onSubmit}>
              {submitText}
            </Button>
          ) : null}
        </Space>
      </div>
    );

  return (
    <Drawer
      {...rest}
      title={renderedTitle}
      open={open}
      onClose={onClose}
      size={DRAWER_SIZE_PX[size]}
      destroyOnHidden
      footer={resolvedFooter}
      styles={{
        body: { paddingBlock: 20, paddingInline: 24 },
        ...styles,
      }}
    >
      {children}
    </Drawer>
  );
}
