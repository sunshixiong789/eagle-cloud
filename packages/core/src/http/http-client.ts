import { useAuthStore } from '../auth/auth-store';
import { refreshAccessToken } from '../auth/oauth-client';
import { tokenStorage } from '../auth/token-storage';
import { isSuperAdmin } from '../permission/rbac';
import { useLocaleStore } from '../store/locale-store';
import { eagleTelemetry } from '../telemetry/telemetry';
import { createTraceContext, generateIdempotencyKey } from '../telemetry/trace';
import { EagleApiError, type EagleErrorPayload } from './types';

export interface RequestOptions extends Omit<RequestInit, 'body'> {
  params?: Record<string, string | number | boolean | undefined | null | Array<string | number>>;
  body?: unknown;
  /** 仅 ROLE_super_admin 跨租户排查时允许显式覆盖 X-Tenant-Id */
  overrideTenantId?: string;
  /** 跳过自动附加 Authorization 头（公开接口） */
  skipAuth?: boolean;
  /** 跳过 401 自动刷新重试 */
  skipAuthRefresh?: boolean;
  /** 幂等键：传 true 自动生成合规 ASCII 键，传字符串使用指定键（对齐后端幂等与文件上传契约） */
  idempotencyKey?: string | true;
  /** 单次请求超时（毫秒），默认 30000ms（对齐后端网关 read-timeout），传 0 禁用超时 */
  timeoutMs?: number;
  /** 期望的响应解析类型，默认按 Content-Type 自动判定 JSON / Text */
  responseType?: 'auto' | 'json' | 'text' | 'blob';
}

export interface HttpResponseWithMeta<T> {
  data: T;
  status: number;
  headers: Headers;
  traceId: string;
}

export interface HttpClientConfig {
  baseUrl: string;
  /** 全局默认请求超时（毫秒），默认 30000ms */
  defaultTimeoutMs?: number;
  onUnauthorized?: () => void;
  onApiDeprecated?: (info: { path: string; deprecation?: string; sunset?: string }) => void;
}

const DEFAULT_HTTP_TIMEOUT_MS = 30_000;

let clientConfig: HttpClientConfig = {
  baseUrl: '',
  defaultTimeoutMs: DEFAULT_HTTP_TIMEOUT_MS,
};

export function configureHttpClient(partial: Partial<HttpClientConfig>): void {
  clientConfig = { ...clientConfig, ...partial };
}

export function getHttpClientConfig(): HttpClientConfig {
  return clientConfig;
}

function buildUrl(path: string, params?: RequestOptions['params']): string {
  const base =
    path.startsWith('http://') || path.startsWith('https://')
      ? path
      : `${clientConfig.baseUrl}${path.startsWith('/') ? path : `/${path}`}`;

  if (!params) {
    return base;
  }

  const search = new URLSearchParams();
  for (const [key, value] of Object.entries(params)) {
    if (value === undefined || value === null) {
      continue;
    }
    if (Array.isArray(value)) {
      for (const item of value) {
        search.append(key, String(item));
      }
    } else {
      search.set(key, String(value));
    }
  }

  const qs = search.toString();
  if (!qs) {
    return base;
  }
  return base.includes('?') ? `${base}&${qs}` : `${base}?${qs}`;
}

async function parseErrorResponse(
  response: Response,
  fallbackTraceId: string,
): Promise<EagleApiError> {
  const requestId = response.headers.get('X-Request-Id') ?? undefined;
  const traceId = response.headers.get('X-Trace-Id') ?? fallbackTraceId;

  let payload: EagleErrorPayload | undefined;
  try {
    payload = (await response.json()) as EagleErrorPayload;
  } catch {
    // 网关或非 JSON 响应回落
  }

  const message =
    payload?.message ||
    payload?.error ||
    `HTTP ${response.status} ${response.statusText || 'Request Failed'}`;

  return new EagleApiError(message, {
    status: payload?.status ?? response.status,
    errorCode: payload?.errorCode,
    path: payload?.path,
    requestId,
    traceId,
    payload,
  });
}

async function parseSuccessBody<T>(
  response: Response,
  responseType: RequestOptions['responseType'] = 'auto',
): Promise<T> {
  if (response.status === 204 || response.headers.get('content-length') === '0') {
    return undefined as T;
  }

  if (responseType === 'blob') {
    return (await response.blob()) as unknown as T;
  }
  if (responseType === 'text') {
    return (await response.text()) as unknown as T;
  }
  if (responseType === 'json') {
    return (await response.json()) as T;
  }

  const contentType = response.headers.get('content-type') ?? '';
  if (contentType.includes('application/json')) {
    return (await response.json()) as T;
  }
  return (await response.text()) as unknown as T;
}

/**
 * Eagle Cloud 统一 HTTP 客户端：
 * 1. 无 ApiResult 包装，2xx 直接返回业务 JSON（204 返回 undefined）
 * 2. 自动注入 Bearer Token、Accept-Language、W3C traceparent 与可选 Idempotency-Key
 * 3. 严格遵守安全边界：仅 ROLE_super_admin 允许显式附带 X-Tenant-Id 头
 * 4. 收到 401 时走并发锁 refresh_token 自动换票并重放一次请求
 * 5. 自动感知网关透传的 Deprecation / Sunset 弃用告警响应头并上报可观测性中心
 */
async function executeRequestWithMeta<T>(
  path: string,
  options: RequestOptions = {},
  isRetry = false,
): Promise<HttpResponseWithMeta<T>> {
  const url = buildUrl(path, options.params);
  const headers = new Headers(options.headers);

  if (!headers.has('Accept') && options.responseType !== 'blob') {
    headers.set('Accept', 'application/json');
  }

  // 自动对齐后端双语 i18n（03-api-error.md）
  if (!headers.has('Accept-Language')) {
    headers.set('Accept-Language', useLocaleStore.getState().locale);
  }

  // 注入 W3C Trace Context，与后端 eagle-tracing-starter 串联端到端调用链
  const traceCtx = createTraceContext(true);
  if (!headers.has('traceparent')) {
    headers.set('traceparent', traceCtx.traceparent);
  }

  // 可选幂等键注入
  if (options.idempotencyKey && !headers.has('Idempotency-Key')) {
    const key = options.idempotencyKey === true ? generateIdempotencyKey() : options.idempotencyKey;
    headers.set('Idempotency-Key', key);
  }

  const isFormData = typeof FormData !== 'undefined' && options.body instanceof FormData;
  const isBlob = typeof Blob !== 'undefined' && options.body instanceof Blob;
  let serializedBody: BodyInit | undefined;
  if (options.body !== undefined) {
    if (
      isFormData ||
      isBlob ||
      typeof options.body === 'string' ||
      options.body instanceof URLSearchParams
    ) {
      serializedBody = options.body as BodyInit;
    } else {
      if (!headers.has('Content-Type')) {
        headers.set('Content-Type', 'application/json');
      }
      serializedBody = JSON.stringify(options.body);
    }
  }

  if (!options.skipAuth) {
    const snap = tokenStorage.get();
    if (snap?.accessToken) {
      headers.set('Authorization', `Bearer ${snap.accessToken}`);
    }
  }

  // 多租户安全红线：普通用户携带与 JWT 不一致的 X-Tenant-Id 会被后端直接 403 (17002)，
  // 因此前端仅对 ROLE_super_admin 的显式跨租户透视注入 X-Tenant-Id。
  const authState = useAuthStore.getState();
  const overrideTenant = options.overrideTenantId ?? authState.superAdminOverrideTenantId;
  if (overrideTenant && isSuperAdmin(authState.user?.roles ?? [])) {
    headers.set('X-Tenant-Id', overrideTenant);
  }

  const {
    params: _params,
    body: _body,
    overrideTenantId: _overrideTenantId,
    skipAuth: _skipAuth,
    skipAuthRefresh: _skipAuthRefresh,
    idempotencyKey: _idempotencyKey,
    timeoutMs,
    responseType,
    signal: callerSignal,
    ...fetchInit
  } = options;

  const effectiveTimeoutMs = timeoutMs ?? clientConfig.defaultTimeoutMs ?? DEFAULT_HTTP_TIMEOUT_MS;
  const controller = effectiveTimeoutMs > 0 ? new AbortController() : null;
  let timedOut = false;
  let timeoutTimer: ReturnType<typeof setTimeout> | null = null;

  const forwardCallerAbort = () => {
    controller?.abort(callerSignal?.reason);
  };

  if (controller) {
    if (callerSignal?.aborted) {
      controller.abort(callerSignal.reason);
    } else if (callerSignal) {
      callerSignal.addEventListener('abort', forwardCallerAbort, { once: true });
    }
    timeoutTimer = setTimeout(() => {
      timedOut = true;
      controller.abort(new Error(`Request timed out after ${effectiveTimeoutMs}ms`));
    }, effectiveTimeoutMs);
    (timeoutTimer as unknown as { unref?: () => void })?.unref?.();
  }

  let response: Response;
  try {
    response = await fetch(url, {
      ...fetchInit,
      headers,
      body: serializedBody,
      credentials: 'include',
      signal: controller ? controller.signal : callerSignal,
    });
  } catch (err) {
    if (timedOut) {
      throw new EagleApiError(`请求超时（>${effectiveTimeoutMs}ms），请检查网络或稍后重试`, {
        status: 408,
        path,
        traceId: traceCtx.traceId,
      });
    }
    throw err;
  } finally {
    if (timeoutTimer !== null) {
      clearTimeout(timeoutTimer);
    }
    if (callerSignal && controller) {
      callerSignal.removeEventListener('abort', forwardCallerAbort);
    }
  }

  // 监测后端 @ApiDeprecation 输出的 Deprecation / Sunset 头
  const deprecation = response.headers.get('Deprecation');
  if (deprecation) {
    const info = {
      path,
      deprecation,
      sunset: response.headers.get('Sunset') ?? undefined,
    };
    eagleTelemetry.reportApiDeprecation(info);
    clientConfig.onApiDeprecated?.(info);
  }

  if (response.status === 401 && !isRetry && !options.skipAuth && !options.skipAuthRefresh) {
    const refreshed = await refreshAccessToken();
    if (refreshed) {
      return executeRequestWithMeta<T>(path, options, true);
    }
    clientConfig.onUnauthorized?.();
  }

  if (!response.ok) {
    throw await parseErrorResponse(response, traceCtx.traceId);
  }

  const data = await parseSuccessBody<T>(response, responseType);
  return {
    data,
    status: response.status,
    headers: response.headers,
    traceId: response.headers.get('X-Trace-Id') ?? traceCtx.traceId,
  };
}

async function executeRequest<T>(path: string, options: RequestOptions = {}): Promise<T> {
  const result = await executeRequestWithMeta<T>(path, options);
  return result.data;
}

export const httpClient = {
  request: executeRequest,
  requestWithMeta: executeRequestWithMeta,
  get: <T>(path: string, options?: Omit<RequestOptions, 'method' | 'body'>) =>
    executeRequest<T>(path, { ...options, method: 'GET' }),
  post: <T>(path: string, body?: unknown, options?: Omit<RequestOptions, 'method' | 'body'>) =>
    executeRequest<T>(path, { ...options, method: 'POST', body }),
  put: <T>(path: string, body?: unknown, options?: Omit<RequestOptions, 'method' | 'body'>) =>
    executeRequest<T>(path, { ...options, method: 'PUT', body }),
  patch: <T>(path: string, body?: unknown, options?: Omit<RequestOptions, 'method' | 'body'>) =>
    executeRequest<T>(path, { ...options, method: 'PATCH', body }),
  delete: <T>(path: string, options?: Omit<RequestOptions, 'method'>) =>
    executeRequest<T>(path, { ...options, method: 'DELETE' }),
};
