import type { RemoteModuleDescriptor } from '../module/types';

/**
 * 前端运行期配置契约：
 * 容器启动期由 `deploy/docker/entrypoint.sh` 生成 `/env-config.js` 并挂载到 `window.__EAGLE_RUNTIME_CONFIG__`，
 * 从而实现「一次构建、多环境部署」，无需为不同环境重新打包静态资源。
 */
export interface EagleRuntimeConfig {
  /** 后端网关地址（开发期走 Rsbuild proxy 时留空字符串 ''，生产可留空走同源 Nginx 反代或指定网关域名） */
  gatewayUrl: string;
  /** OAuth2 公开客户端 ID（默认 eagleWeb） */
  oauthClientId: string;
  /** 可选 OAuth2 授权回调 URI（留空时默认 `${window.location.origin}/auth/callback`） */
  oauthRedirectUri: string;
  /** 可选 OIDC 登出后回跳 URI（留空时默认 `${window.location.origin}/login`） */
  oauthPostLogoutRedirectUri: string;
  /** 多租户模式开关（对齐后端 eagle.tenant.enabled，默认 true） */
  tenantEnabled: boolean;
  /** 是否启用前端 Mock（开发演示态开启，生产强制 false） */
  enableMock: boolean;
  /** 是否开启 Module Federation 2.0 远程微模块动态装载 */
  enableRemoteMf: boolean;
  /** 是否启用 @eagle/ai Copilot 入口（生产默认 false，接入真实后端 AI 网关后开启） */
  enableAi: boolean;
  /** 后端 AI 流式对话端点路径（默认 /system/api/ai/chat） */
  aiEndpoint: string;
  /** 可选前端可观测性上报端点（为空时仅走默认 Reporter） */
  telemetryEndpoint: string;
  /** 允许加载 MF 2.0 远程模块的来源白名单（如 ["https://ops.eagle.io"]；生产非同源远程必须显式声明） */
  allowedRemoteOrigins: string[];
  /** 动态 MF 2.0 远程微模块清单 */
  remotes: RemoteModuleDescriptor[];
}

export type PartialRuntimeConfig = Partial<EagleRuntimeConfig>;

declare global {
  interface Window {
    __EAGLE_RUNTIME_CONFIG__?: PartialRuntimeConfig;
  }
}

const DEFAULT_RUNTIME_CONFIG: EagleRuntimeConfig = {
  gatewayUrl: '',
  oauthClientId: 'eagleWeb',
  oauthRedirectUri: '',
  oauthPostLogoutRedirectUri: '',
  tenantEnabled: true,
  enableMock: false,
  enableRemoteMf: false,
  enableAi: false,
  aiEndpoint: '/system/api/ai/chat',
  telemetryEndpoint: '',
  allowedRemoteOrigins: [],
  remotes: [],
};

let resolvedConfig: EagleRuntimeConfig | null = null;

function parseBoolean(value: unknown, fallback: boolean): boolean {
  if (typeof value === 'boolean') {
    return value;
  }
  if (typeof value === 'string') {
    const normalized = value.trim().toLowerCase();
    if (normalized === 'true' || normalized === '1') {
      return true;
    }
    if (normalized === 'false' || normalized === '0') {
      return false;
    }
  }
  return fallback;
}

function parseOriginList(value: unknown, fallback: string[]): string[] {
  if (Array.isArray(value)) {
    return value
      .map((item) => (typeof item === 'string' ? item.trim() : ''))
      .filter((item) => item.length > 0);
  }
  if (typeof value === 'string') {
    return value
      .split(',')
      .map((item) => item.trim())
      .filter((item) => item.length > 0);
  }
  return fallback;
}

function readWindowRuntimeConfig(): PartialRuntimeConfig {
  if (typeof window === 'undefined') {
    return {};
  }
  return window.__EAGLE_RUNTIME_CONFIG__ ?? {};
}

/**
 * 解析并缓存运行期配置，优先级：
 * `window.__EAGLE_RUNTIME_CONFIG__` > 构建期环境变量回退（`buildTimeFallback`） > 默认值。
 */
export function resolveRuntimeConfig(
  buildTimeFallback: PartialRuntimeConfig = {},
): EagleRuntimeConfig {
  const winCfg = readWindowRuntimeConfig();

  const merged: EagleRuntimeConfig = {
    gatewayUrl:
      winCfg.gatewayUrl ?? buildTimeFallback.gatewayUrl ?? DEFAULT_RUNTIME_CONFIG.gatewayUrl,
    oauthClientId:
      winCfg.oauthClientId ??
      buildTimeFallback.oauthClientId ??
      DEFAULT_RUNTIME_CONFIG.oauthClientId,
    oauthRedirectUri:
      winCfg.oauthRedirectUri ??
      buildTimeFallback.oauthRedirectUri ??
      DEFAULT_RUNTIME_CONFIG.oauthRedirectUri,
    oauthPostLogoutRedirectUri:
      winCfg.oauthPostLogoutRedirectUri ??
      buildTimeFallback.oauthPostLogoutRedirectUri ??
      DEFAULT_RUNTIME_CONFIG.oauthPostLogoutRedirectUri,
    tenantEnabled: parseBoolean(
      winCfg.tenantEnabled ?? buildTimeFallback.tenantEnabled,
      DEFAULT_RUNTIME_CONFIG.tenantEnabled,
    ),
    enableMock: parseBoolean(
      winCfg.enableMock ?? buildTimeFallback.enableMock,
      DEFAULT_RUNTIME_CONFIG.enableMock,
    ),
    enableRemoteMf: parseBoolean(
      winCfg.enableRemoteMf ?? buildTimeFallback.enableRemoteMf,
      DEFAULT_RUNTIME_CONFIG.enableRemoteMf,
    ),
    enableAi: parseBoolean(
      winCfg.enableAi ?? buildTimeFallback.enableAi,
      DEFAULT_RUNTIME_CONFIG.enableAi,
    ),
    aiEndpoint:
      winCfg.aiEndpoint ?? buildTimeFallback.aiEndpoint ?? DEFAULT_RUNTIME_CONFIG.aiEndpoint,
    telemetryEndpoint:
      winCfg.telemetryEndpoint ??
      buildTimeFallback.telemetryEndpoint ??
      DEFAULT_RUNTIME_CONFIG.telemetryEndpoint,
    allowedRemoteOrigins: parseOriginList(
      winCfg.allowedRemoteOrigins ?? buildTimeFallback.allowedRemoteOrigins,
      DEFAULT_RUNTIME_CONFIG.allowedRemoteOrigins,
    ),
    remotes:
      Array.isArray(winCfg.remotes) && winCfg.remotes.length > 0
        ? winCfg.remotes
        : (buildTimeFallback.remotes ?? DEFAULT_RUNTIME_CONFIG.remotes),
  };

  resolvedConfig = merged;
  return merged;
}

export function getRuntimeConfig(): EagleRuntimeConfig {
  return resolvedConfig ?? resolveRuntimeConfig();
}

export function resetRuntimeConfigForTest(): void {
  resolvedConfig = null;
}
