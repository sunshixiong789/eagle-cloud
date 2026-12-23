import {
  createTraceContext,
  getHttpClientConfig,
  getRuntimeConfig,
  tokenStorage,
  useAuthStore,
  useLocaleStore,
} from '@eagle/core';
import { DefaultChatTransport } from 'ai';
import { useAiRegistryStore } from '../registry/ai-registry';

export interface EagleChatTransportOptions {
  /** 可覆盖默认运行期配置的 AI 流式接口路径 */
  api?: string;
}

/**
 * 创建与 Eagle Cloud 底座深度对齐的 Vercel AI SDK v7 Transport：
 * - 自动注入 Bearer Token、Accept-Language 与 W3C traceparent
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
