import {
  EagleApiError,
  generateIdempotencyKey,
  httpClient,
  normalizeSpringPage,
  type PageLike,
  type SpringPage,
  type SpringPageQuery,
} from '@eagle/core';
import type { SystemSchemas } from './contract-types';
import { EAGLE_ERROR_CODE } from './generated/error-codes';

/**
 * 派生自 OpenAPI 契约：com.eagle.system.file.interfaces.dto.response.FileMetadataResponse
 */
export type FileMetadataResponse = SystemSchemas['FileMetadataResponse'];

export interface FileUploadOutcome {
  status: 'published' | 'pending';
  metadata: FileMetadataResponse;
  retryAfterSeconds?: number;
  idempotencyKey: string;
}

export interface FileUploadOptions {
  /** 可选幂等键（丢失响应后重试原文件时请复用同一键） */
  idempotencyKey?: string;
  signal?: AbortSignal;
}

export interface FileUploadAndPollOptions extends FileUploadOptions {
  /** 202 暂存态最大轮询次数（默认 8，对齐后端自动恢复轮次上限） */
  maxPollAttempts?: number;
  /** 可覆盖后端 Retry-After 的最小/测试轮询间隔（毫秒） */
  pollIntervalMs?: number;
  onStatusChange?: (outcome: FileUploadOutcome) => void;
}

function parseRetryAfterSeconds(headers: Headers, fallback = 5): number {
  const raw = headers.get('Retry-After');
  if (!raw) {
    return fallback;
  }
  const parsed = Number.parseInt(raw, 10);
  if (!Number.isNaN(parsed) && parsed > 0) {
    return parsed;
  }
  return fallback;
}

function sleep(ms: number, signal?: AbortSignal): Promise<void> {
  return new Promise((resolve, reject) => {
    if (signal?.aborted) {
      reject(new DOMException('Upload polling aborted', 'AbortError'));
      return;
    }
    const timer = setTimeout(() => {
      signal?.removeEventListener('abort', onAbort);
      resolve();
    }, ms);
    const onAbort = () => {
      clearTimeout(timer);
      reject(new DOMException('Upload polling aborted', 'AbortError'));
    };
    signal?.addEventListener('abort', onAbort, { once: true });
  });
}

export const fileApi = {
  /**
   * POST /system/api/files
   * 严格对齐 oss-minio.md：
   * - 201 Created：对象已同步写入并发布
   * - 202 Accepted：对象已暂存数据库等待后台恢复发布，返回同一文件 ID 与 Retry-After
   */
  async upload(file: File | Blob, options: FileUploadOptions = {}): Promise<FileUploadOutcome> {
    const idempotencyKey = options.idempotencyKey ?? generateIdempotencyKey('file');
    const formData = new FormData();
    formData.append('file', file);

    const res = await httpClient.requestWithMeta<FileMetadataResponse>('/system/api/files', {
      method: 'POST',
      body: formData,
      idempotencyKey,
      signal: options.signal,
    });

    if (res.status === 202) {
      return {
        status: 'pending',
        metadata: res.data,
        retryAfterSeconds: parseRetryAfterSeconds(res.headers, 5),
        idempotencyKey,
      };
    }

    return {
      status: 'published',
      metadata: res.data,
      idempotencyKey,
    };
  },

  /**
   * GET /system/api/files/{id}/info
   * - 200 OK：已发布
   * - 202 Accepted：仍在恢复发布中
   * - 409 (RECOVERY_EXHAUSTED=40010)：恢复耗尽，必须停止轮询
   */
  async getInfo(
    id: number,
    signal?: AbortSignal,
  ): Promise<{
    status: 'published' | 'pending';
    metadata: FileMetadataResponse;
    retryAfterSeconds?: number;
  }> {
    const res = await httpClient.requestWithMeta<FileMetadataResponse>(
      `/system/api/files/${id}/info`,
      {
        method: 'GET',
        signal,
      },
    );
    if (res.status === 202) {
      return {
        status: 'pending',
        metadata: res.data,
        retryAfterSeconds: parseRetryAfterSeconds(res.headers, 5),
      };
    }
    return {
      status: 'published',
      metadata: res.data,
    };
  },

  /**
   * 上传并在遇到 202 暂存态时按 Retry-After 自动轮询直至发布完成或遇 409(40010) 终止。
   */
  async uploadAndAwaitPublish(
    file: File | Blob,
    options: FileUploadAndPollOptions = {},
  ): Promise<FileUploadOutcome> {
    const initial = await fileApi.upload(file, options);
    options.onStatusChange?.(initial);

    if (initial.status === 'published') {
      return initial;
    }

    const maxAttempts = options.maxPollAttempts ?? 8;
    let current = initial;

    for (let attempt = 0; attempt < maxAttempts; attempt += 1) {
      const delayMs = options.pollIntervalMs ?? (current.retryAfterSeconds ?? 5) * 1000;
      await sleep(delayMs, options.signal);

      try {
        const info = await fileApi.getInfo(current.metadata.id, options.signal);
        current = {
          ...info,
          idempotencyKey: initial.idempotencyKey,
        };
        options.onStatusChange?.(current);
        if (current.status === 'published') {
          return current;
        }
      } catch (err) {
        if (
          err instanceof EagleApiError &&
          (err.status === 409 || err.errorCode === EAGLE_ERROR_CODE.RECOVERY_EXHAUSTED)
        ) {
          throw err;
        }
        throw err;
      }
    }

    return current;
  },

  /** GET /system/api/files/{id}：携带 Bearer Token 安全流式下载 */
  async downloadBlob(id: number, signal?: AbortSignal): Promise<Blob> {
    return httpClient.get<Blob>(`/system/api/files/${id}`, {
      responseType: 'blob',
      signal,
    });
  },

  /** 触发浏览器保存文件 */
  async triggerDownload(id: number, filename?: string): Promise<void> {
    const blob = await fileApi.downloadBlob(id);
    if (typeof window === 'undefined' || typeof document === 'undefined') {
      return;
    }
    const objectUrl = URL.createObjectURL(blob);
    try {
      const anchor = document.createElement('a');
      anchor.href = objectUrl;
      anchor.download = filename || `file-${id}`;
      document.body.appendChild(anchor);
      anchor.click();
      anchor.remove();
    } finally {
      URL.revokeObjectURL(objectUrl);
    }
  },

  /** DELETE /system/api/files/{id}：软删除文件 */
  async delete(id: number): Promise<void> {
    await httpClient.delete<void>(`/system/api/files/${id}`);
  },

  /** GET /system/api/files/page：分页查询文件清单（后端返回 StablePageFileMetadataResponse，统一规整为 SpringPage） */
  async queryPage(
    query: SpringPageQuery,
    signal?: AbortSignal,
  ): Promise<SpringPage<FileMetadataResponse>> {
    const raw = await httpClient.get<PageLike<FileMetadataResponse>>('/system/api/files/page', {
      params: {
        page: query.page,
        size: query.size,
        sort: query.sort ?? 'id,desc',
      },
      signal,
    });
    return normalizeSpringPage(raw);
  },
};
