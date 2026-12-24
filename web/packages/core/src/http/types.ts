/**
 * Eagle Cloud HTTP 契约类型（严格对齐 .agents/rules/03-api-error.md）：
 * - 成功响应直接返回业务 JSON（无 ApiResult 包装）
 * - 错误响应由 GlobalExceptionHandler 统一输出
 */

export interface EagleErrorPayload {
  timestamp?: string;
  status: number;
  error?: string;
  message: string;
  path?: string;
  /** 仅后端 AppException 业务异常携带（如 10001、17002、20001、50001） */
  errorCode?: number;
}

export class EagleApiError extends Error {
  readonly status: number;
  readonly errorCode?: number;
  readonly path?: string;
  readonly requestId?: string;
  readonly traceId?: string;
  readonly payload?: EagleErrorPayload;

  constructor(
    message: string,
    options: {
      status: number;
      errorCode?: number;
      path?: string;
      requestId?: string;
      traceId?: string;
      payload?: EagleErrorPayload;
    },
  ) {
    super(message);
    this.name = 'EagleApiError';
    this.status = options.status;
    this.errorCode = options.errorCode;
    this.path = options.path;
    this.requestId = options.requestId;
    this.traceId = options.traceId;
    this.payload = options.payload;
  }
}

/**
 * Spring Data Page<T> 响应结构（page / number 从 0 开始）
 */
export interface SpringPage<T> {
  content: T[];
  totalElements: number;
  totalPages: number;
  size: number;
  number: number;
  first: boolean;
  last: boolean;
  empty: boolean;
}

/**
 * Eagle 后端稳定分页 DTO 响应结构（StablePage<T>，如 /api/files/page、/roles/page、/api/tenants/page）
 */
export interface StablePage<T> {
  items: T[];
  page: number;
  size: number;
  total: number;
  totalPages: number;
}

export type PageLike<T> = SpringPage<T> | StablePage<T>;

export interface SpringPageQuery {
  /** 0-based 页码 */
  page: number;
  /** 每页条数 */
  size: number;
  /** Spring Data sort 参数，如 'createTime,desc' */
  sort?: string;
}

export interface UiPagination {
  /** AntD Table 1-based 当前页 */
  current: number;
  pageSize: number;
  total: number;
}
