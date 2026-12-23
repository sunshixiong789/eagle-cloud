import { InboxOutlined, UploadOutlined } from '@ant-design/icons';
import { generateIdempotencyKey } from '@eagle/core';
import { App as AntdApp, Button, Tag, Typography, Upload, type UploadProps } from 'antd';
import { useRef, useState } from 'react';
import { formatApiError } from '../utils/error-feedback';

export interface EagleUploadResult {
  status: 'published' | 'pending';
  id: number | string;
  name: string;
  url?: string;
}

export interface EagleUploadProps {
  /** 由业务层或 @eagle/api-sdk 提供的上传执行器（自动透传幂等键与状态回调） */
  uploader: (
    file: File,
    ctx: {
      idempotencyKey: string;
      onPending?: () => void;
    },
  ) => Promise<EagleUploadResult>;
  /** 单文件大小上限（MiB），默认 8，对齐后端 EAGLE_FILE_MAX_SIZE_MB */
  maxSizeMb?: number;
  /** 允许的扩展名列表（如 ['.pdf', '.png', '.xlsx']） */
  allowedExtensions?: string[];
  /** 拖拽模式或按钮模式 */
  variant?: 'dragger' | 'button';
  buttonText?: string;
  hint?: string;
  disabled?: boolean;
  onUploaded?: (result: EagleUploadResult) => void;
}

/**
 * 对齐 Eagle Cloud 后端文件上传契约的统一上传组件：
 * - 自动为每笔上传生成并保留 Idempotency-Key（重试时复用，防重且不重复计配额）
 * - 支持 201 同步完成与 202 暂存等待后台恢复发布态提示
 * - 对 40003 / 40009 / 40010 / 40011 / 40013 等业务错误码统一给出可读提示与 TraceId
 */
export function EagleUpload({
  uploader,
  maxSizeMb = 8,
  allowedExtensions,
  variant = 'dragger',
  buttonText = '上传文件',
  hint,
  disabled,
  onUploaded,
}: EagleUploadProps) {
  const { message } = AntdApp.useApp();
  const [pendingCount, setPendingCount] = useState(0);
  const keyMapRef = useRef(new WeakMap<File, string>());

  const beforeUpload: UploadProps['beforeUpload'] = (file) => {
    const maxBytes = maxSizeMb * 1024 * 1024;
    if (file.size > maxBytes) {
      void message.error(`文件体积超过 ${maxSizeMb} MiB 上限`);
      return Upload.LIST_IGNORE;
    }

    if (allowedExtensions && allowedExtensions.length > 0) {
      const lower = file.name.toLowerCase();
      const matched = allowedExtensions.some((ext) => lower.endsWith(ext.toLowerCase()));
      if (!matched) {
        void message.error(`不支持的文件类型，仅允许：${allowedExtensions.join(', ')}`);
        return Upload.LIST_IGNORE;
      }
    }

    return true;
  };

  const customRequest: UploadProps['customRequest'] = async (options) => {
    const rawFile = options.file;
    if (!(rawFile instanceof File)) {
      options.onError?.(new Error('仅支持浏览器标准 File 对象上传'));
      return;
    }

    let idempotencyKey = keyMapRef.current.get(rawFile);
    if (!idempotencyKey) {
      idempotencyKey = generateIdempotencyKey('upload');
      keyMapRef.current.set(rawFile, idempotencyKey);
    }

    let markedPending = false;
    try {
      const result = await uploader(rawFile, {
        idempotencyKey,
        onPending: () => {
          if (!markedPending) {
            markedPending = true;
            setPendingCount((c) => c + 1);
            void message.info('文件已暂存，正在等待后台完成对象存储发布...');
          }
        },
      });
      if (markedPending) {
        setPendingCount((c) => Math.max(0, c - 1));
      }
      options.onSuccess?.(result);
      onUploaded?.(result);
      void message.success(
        result.status === 'pending'
          ? `${result.name} 已受理暂存，后台将继续自动发布`
          : `${result.name} 上传成功`,
      );
    } catch (error) {
      if (markedPending) {
        setPendingCount((c) => Math.max(0, c - 1));
      }
      const formatted = formatApiError(error);
      const traceSuffix = formatted.traceId ? `（TraceId: ${formatted.traceId.slice(0, 12)}）` : '';
      void message.error(`${formatted.description}${traceSuffix}`);
      options.onError?.(error instanceof Error ? error : new Error(formatted.description));
    }
  };

  const statusBanner =
    pendingCount > 0 ? (
      <div className="mb-2 flex items-center gap-2">
        <Tag color="processing">后台发布轮询中 ({pendingCount})</Tag>
        <Typography.Text type="secondary" className="text-xs">
          已启用 Idempotency-Key 防重保护，请勿重复提交相同文件
        </Typography.Text>
      </div>
    ) : null;

  if (variant === 'button') {
    return (
      <div>
        {statusBanner}
        <Upload beforeUpload={beforeUpload} customRequest={customRequest} disabled={disabled}>
          <Button icon={<UploadOutlined />} disabled={disabled}>
            {buttonText}
          </Button>
        </Upload>
      </div>
    );
  }

  return (
    <div>
      {statusBanner}
      <Upload.Dragger beforeUpload={beforeUpload} customRequest={customRequest} disabled={disabled}>
        <p className="ant-upload-drag-icon">
          <InboxOutlined />
        </p>
        <p className="ant-upload-text">点击或拖拽文件到此区域上传</p>
        <p className="ant-upload-hint">
          {hint ??
            `单文件最大 ${maxSizeMb} MiB${allowedExtensions?.length ? `，支持 ${allowedExtensions.join(' / ')}` : ''}；自动启用幂等防重与 202 暂存恢复`}
        </p>
      </Upload.Dragger>
    </div>
  );
}
