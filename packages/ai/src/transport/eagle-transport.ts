import {
  createTraceContext,
  getHttpClientConfig,
  getRuntimeConfig,
  getValidAccessToken,
  refreshAccessToken,
  tokenStorage,
  useAuthStore,
  useLocaleStore,
} from '@eagle/core';
import { DefaultChatTransport } from 'ai';
import { useAiRegistryStore } from '../registry/ai-registry';

export interface EagleChatTransportOptions {
  /** 可覆盖默认运行期配置的 AI 流式接口路径 */
  api?: string;
  /** 可选自定义底层 fetch（用于测试或特殊代理注入） */
  fetch?: typeof fetch;
}

/**
 * 复用 @eagle/core 并发锁令牌刷新能力的 AI 流式请求 fetch 包装器：
 * - 发送前若本地 AccessToken 已临近过期，自动先无感续期
 * - 若网关返回 401，调用 refreshAccessToken() 换票并携带新 Bearer Token 重试一次
 * - 刷新失败时触发全局 onUnauthorized 回调
 */
export function createEagleAuthorizedFetch(
  baseFetch: typeof fetch = globalThis.fetch,
): typeof fetch {
  return async (input: RequestInfo | URL, init?: RequestInit): Promise<Response> => {
    const initialHeaders = new Headers(init?.headers);
    const snap = tokenStorage.get();
    if (snap && !snap.accessToken.startsWith('mock.') && tokenStorage.isExpired()) {
      const fresh = await getValidAccessToken();
      if (fresh) {
        initialHeaders.set('Authorization', `Bearer ${fresh}`);
      }
    }

    const firstResponse = await baseFetch(input, {
      ...init,
      headers: initialHeaders,
    });

    if (firstResponse.status !== 401) {
      return firstResponse;
    }

    const refreshed = await refreshAccessToken();
    if (!refreshed?.accessToken) {
      getHttpClientConfig().onUnauthorized?.();
      return firstResponse;
    }

    const retryHeaders = new Headers(init?.headers);
    retryHeaders.set('Authorization', `Bearer ${refreshed.accessToken}`);
    return baseFetch(input, {
      ...init,
      headers: retryHeaders,
    });
  };
}

/**
 * 创建与 Eagle Cloud 底座深度对齐的 Vercel AI SDK v7 Transport：
 * - 自动注入 Bearer Token、Accept-Language 与 W3C traceparent
 * - 内置 401 自动换票重试（复用 @eagle/core 并发刷新锁）
 * - 随每轮对话附带当前租户标识、脱敏页面上下文及当前用户 RBAC 允许的工具清单
 * - 零前端模型密钥，所有推理均经由后端网关转发
 */
export function createEagleChatTransport(options: EagleChatTransportOptions = {}) {
  const runtimeCfg = getRuntimeConfig();
  const baseUrl = getHttpClientConfig().baseUrl;
  const endpoint = options.api ?? runtimeCfg.aiEndpoint ?? '/system/api/ai/chat';
  const resolvedApi =
    endpoint.startsWith('http://') || endpoint.startsWith('https://')
      ? endpoint
      : `${baseUrl}${endpoint.startsWith('/') ? endpoint : `/${endpoint}`}`;

  return new DefaultChatTransport({
    api: resolvedApi,
    credentials: 'include',
    fetch: createEagleAuthorizedFetch(options.fetch ?? globalThis.fetch),
    headers: () => {
      const headers: Record<string, string> = {
        'Accept-Language': useLocaleStore.getState().locale,
        traceparent: createTraceContext(true).traceparent,
      };
      const snap = tokenStorage.get();
      if (snap?.accessToken) {
        headers.Authorization = `Bearer ${snap.accessToken}`;
      }
      return headers;
    },
    body: () => {
      const auth = useAuthStore.getState();
      const registry = useAiRegistryStore.getState();
      return {
        tenantId: auth.user?.tenantId ?? null,
        pageContexts: registry.getActiveContexts(),
        availableTools: registry.listAuthorizedTools(),
      };
    },
  });
}
