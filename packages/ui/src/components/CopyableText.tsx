import { CheckOutlined, CopyOutlined } from '@ant-design/icons';
import { App as AntdApp, Tooltip } from 'antd';
import { useCallback, useEffect, useRef, useState } from 'react';

export interface CopyableTextProps {
  /** 要复制的实际文本值 */
  value: string;
  /** 展示文本（默认同 value） */
  display?: string;
  /** 是否使用等宽字体（默认 true，适合 ID / code / traceId / URI） */
  mono?: boolean;
  /** 展示样式：code 带浅底胶囊，plain 纯文本 */
  variant?: 'code' | 'plain';
  /** 复制成功提示文案 */
  copiedMessage?: string;
  /** 最大宽度 Tailwind 类（如 max-w-48），超长省略 */
  maxWidthClassName?: string;
  className?: string;
}

/**
 * 统一可复制标识文本组件（适用于 traceId、accountId、tenantId、roleCode、JTI、请求路径等）：
 * - 一键复制并给出图标切换 + 全局轻提示
 * - 默认等宽字体（`font-mono`）与语义化浅底胶囊
 */
export function CopyableText({
  value,
  display,
  mono = true,
  variant = 'code',
  copiedMessage = '已复制到剪贴板',
  maxWidthClassName,
  className = '',
}: CopyableTextProps) {
  const { message } = AntdApp.useApp();
  const [copied, setCopied] = useState(false);
  const timerRef = useRef<number | null>(null);

  useEffect(() => {
    return () => {
      if (timerRef.current !== null) {
        window.clearTimeout(timerRef.current);
      }
    };
  }, []);

  const handleCopy = useCallback(async () => {
    try {
      if (typeof navigator !== 'undefined' && navigator.clipboard?.writeText) {
        await navigator.clipboard.writeText(value);
      }
      setCopied(true);
      void message.success(copiedMessage);
      if (timerRef.current !== null) {
        window.clearTimeout(timerRef.current);
      }
      timerRef.current = window.setTimeout(() => setCopied(false), 1600);
    } catch {
      void message.warning('当前环境不支持自动复制，请手动选择文本');
    }
  }, [value, copiedMessage, message]);

  const label = display ?? value;

  return (
    <span
      className={`inline-flex max-w-full items-center gap-1.5 align-middle ${
        variant === 'code'
          ? 'rounded-md border border-eagle-border-subtle bg-eagle-subtle px-1.5 py-0.5 text-xs text-eagle-text'
          : 'text-xs text-eagle-text'
      } ${mono ? 'font-mono' : ''} ${className}`}
    >
      <span title={label} className={`truncate ${maxWidthClassName ?? ''}`}>
        {label}
      </span>
      <Tooltip title={copied ? '已复制' : '复制'}>
        <button
          type="button"
          aria-label={`复制 ${label}`}
          onClick={(e) => {
            e.stopPropagation();
            void handleCopy();
          }}
          className="inline-flex shrink-0 cursor-pointer items-center border-0 bg-transparent p-0 text-eagle-muted transition-colors hover:text-eagle-brand"
        >
          {copied ? (
            <CheckOutlined className="text-[11px] text-eagle-success" />
          ) : (
            <CopyOutlined className="text-[11px]" />
          )}
        </button>
      </Tooltip>
    </span>
  );
}
