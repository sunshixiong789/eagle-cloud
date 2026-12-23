import { EagleApiError } from '@eagle/core';

export interface FormattedApiError {
  title: string;
  description: string;
  traceId?: string;
  requestId?: string;
  errorCode?: number;
  status?: number;
}

const KNOWN_ERROR_CODE_HINTS: Record<number, string> = {
  17002: '禁止跨租户访问（普通用户不可覆盖租户上下文），请通过右上角租户切换器重新换票。',
  20020: '该角色仍被租户成员引用，请先解除成员关联后再删除。',
  40003: '上传文件体积超出服务端允许上限，请压缩或分拆后重试。',
  40009: '检测到重复幂等键冲突（文件已删除或内容变化），请发起新的上传。',
  40010: '文件后台恢复多次失败，请停止重试并携带 TraceId 联系平台运维。',
  40011: '当前租户逻辑存储配额不足，请清理历史文件或申请扩容。',
  40013: '当前租户并发上传数已达上限，请稍后重试。',
};

const HTTP_STATUS_TITLES: Record<number, string> = {
  401: '登录会话已失效',
  403: '无权执行当前操作',
  404: '请求的资源不存在',
  409: '资源状态冲突',
  413: '请求载荷超出限制',
  429: '请求过于频繁，请稍后再试',
  503: '服务暂时不可用，请稍后重试',
};

/**
 * 将后端 EagleApiError / 未知异常映射为统一的用户可读提示与排障追踪 ID（TraceId / RequestId）。
 */
export function formatApiError(error: unknown): FormattedApiError {
  if (error instanceof EagleApiError) {
    const codeHint = error.errorCode ? KNOWN_ERROR_CODE_HINTS[error.errorCode] : undefined;
    const title = HTTP_STATUS_TITLES[error.status] ?? `请求失败 (${error.status})`;
    const description = codeHint ?? error.message;
    return {
      title,
      description,
      traceId: error.traceId,
      requestId: error.requestId,
      errorCode: error.errorCode,
      status: error.status,
    };
  }

  if (error instanceof Error) {
    return {
      title: '操作异常',
      description: error.message,
    };
  }

  return {
    title: '未知错误',
    description: String(error),
  };
}
