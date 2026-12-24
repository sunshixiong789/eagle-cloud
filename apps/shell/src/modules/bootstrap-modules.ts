import {
  type AppModule,
  configureHttpClient,
  configureOAuthClient,
  createBeaconTelemetryReporter,
  type EagleRuntimeConfig,
  eagleTelemetry,
  installAuthCrossTabSync,
  moduleRegistry,
  type RemoteModuleDescriptor,
  resolveRuntimeConfig,
  type ShellRuntimeContext,
  useAuthStore,
} from '@eagle/core';
import systemModule from '@eagle/module-system';
import { lazy } from 'react';

export function getShellEnv(): EagleRuntimeConfig {
  const defaultRemotes: RemoteModuleDescriptor[] = [
    {
      mfName: 'ops_remote',
      entry: import.meta.env.PUBLIC_OPS_REMOTE_ENTRY ?? 'http://localhost:3001/mf-manifest.json',
      exposedModule: './module',
      displayName: '运维观测中心 (ops_remote)',
    },
  ];

  const resolved = resolveRuntimeConfig({
    gatewayUrl: import.meta.env.PUBLIC_GATEWAY_URL ?? '',
    oauthClientId: import.meta.env.PUBLIC_OAUTH_CLIENT_ID ?? 'eagleWeb',
    oauthRedirectUri: import.meta.env.PUBLIC_OAUTH_REDIRECT_URI ?? '',
    oauthPostLogoutRedirectUri: import.meta.env.PUBLIC_OAUTH_POST_LOGOUT_REDIRECT_URI ?? '',
    tenantEnabled: (import.meta.env.PUBLIC_TENANT_ENABLED ?? 'true') === 'true',
    enableMock: import.meta.env.DEV
      ? (import.meta.env.PUBLIC_ENABLE_MOCK ?? 'true') === 'true'
      : false,
    enableRemoteMf: (import.meta.env.PUBLIC_ENABLE_REMOTE_MF ?? 'false') === 'true',
    enableAi: import.meta.env.DEV
      ? (import.meta.env.PUBLIC_ENABLE_AI ?? 'true') === 'true'
      : (import.meta.env.PUBLIC_ENABLE_AI ?? 'false') === 'true',
    aiEndpoint: import.meta.env.PUBLIC_AI_ENDPOINT ?? '/system/api/ai/chat',
    telemetryEndpoint: import.meta.env.PUBLIC_TELEMETRY_ENDPOINT ?? '',
    allowedRemoteOrigins: (import.meta.env.PUBLIC_ALLOWED_REMOTE_ORIGINS ?? '')
      .split(',')
      .map((item) => item.trim())
      .filter(Boolean),
    remotes: defaultRemotes,
  });

  // 生产构建强制禁用前端 Mock 模式，防止误配置或静态 CDN 部署直接落入演示态
  return import.meta.env.DEV ? resolved : { ...resolved, enableMock: false };
}

let initialized = false;

/**
 * 启动期模块装配器：
 * - 运行期优先读取容器注入的 `window.__EAGLE_RUNTIME_CONFIG__`（/env-config.js），实现一次构建多环境部署
 * - 第一阶段（默认）：所有模块作为 Monorepo 本地包直装，零延迟热更新
 * - 第二阶段（开启 enableRemoteMf=true）：通过 MF 2.0 Manifest 协议动态远程加载业务微模块，
 *   远程服务离线时自动记录降级状态并上报可观测中心，绝不阻塞主基座启动
 */
export async function initializeShellRuntime(): Promise<void> {
  if (initialized) {
    return;
  }
  initialized = true;

  const env = getShellEnv();

  eagleTelemetry.configure({
    release: import.meta.env.PUBLIC_APP_RELEASE || 'dev',
    getContext: () => ({
      tenantId: useAuthStore.getState().user?.tenantId ?? null,
      routePath: typeof window !== 'undefined' ? window.location.pathname : undefined,
    }),
  });
  eagleTelemetry.installBrowserObservers();
  if (env.telemetryEndpoint) {
    eagleTelemetry.addReporter(createBeaconTelemetryReporter(env.telemetryEndpoint));
  }

  installAuthCrossTabSync();
  useAuthStore.getState().setTenantEnabled(env.tenantEnabled);

  configureOAuthClient({
    // 开发态 Token 请求走 Rsbuild 同源代理；浏览器顶层 /oauth2/authorize 跳转直达后端避免与前端 /login 冲突
    baseUrl: import.meta.env.DEV ? '' : env.gatewayUrl,
    authorizeBaseUrl: import.meta.env.DEV
      ? env.gatewayUrl || 'http://localhost:8080'
      : env.gatewayUrl,
    clientId: env.oauthClientId,
    ...(env.oauthRedirectUri ? { redirectUri: env.oauthRedirectUri } : {}),
    ...(env.oauthPostLogoutRedirectUri
      ? { postLogoutRedirectUri: env.oauthPostLogoutRedirectUri }
      : {}),
  });

  configureHttpClient({
    baseUrl: import.meta.env.DEV ? '' : env.gatewayUrl,
    onUnauthorized: () => {
      void useAuthStore.getState().logout(false);
    },
  });

  await useAuthStore.getState().hydrate(env.enableMock);

  // 仅开发模式允许装载 MSW，由 bundler 在生产构建期自动剔除 @eagle/mocks 依赖
  if (
    import.meta.env.DEV &&
    (env.enableMock || useAuthStore.getState().mockMode) &&
    typeof window !== 'undefined'
  ) {
    const { startBrowserMockWorker } = await import('@eagle/mocks/browser');
    await startBrowserMockWorker();
  }

  const ctx: ShellRuntimeContext = {
    getGatewayBaseUrl: () => (import.meta.env.DEV ? '' : env.gatewayUrl),
    isMockMode: () => useAuthStore.getState().mockMode,
  };

  // 1. 装载本地核心系统模块（modules/* 纯源码直装）
  moduleRegistry.register(systemModule, ctx);

  // 1.5 仅在开发模式下挂载 UI 组件画廊，生产构建由 bundler 自动 Tree-Shaking 剔除
  if (import.meta.env.DEV) {
    const DevUiGalleryPage = lazy(() =>
      import('../pages/DevUiGalleryPage').then((m) => ({ default: m.DevUiGalleryPage })),
    );
    const devGalleryModule: AppModule = {
      id: 'dev-ui-gallery',
      name: 'UI 组件画廊',
      source: 'local',
      version: '0.1.0',
      locales: {
        'zh-CN': { 'dev.menu.uiGallery': 'UI 组件画廊' },
        'en-US': { 'dev.menu.uiGallery': 'UI Gallery' },
      },
      menus: [
        {
          key: 'dev:ui-gallery',
          label: 'dev.menu.uiGallery',
          path: '/__dev/ui-gallery',
          icon: 'palette',
          order: 999,
        },
      ],
      routes: [
        {
          path: '/__dev/ui-gallery',
          title: 'dev.menu.uiGallery',
          element: DevUiGalleryPage,
        },
      ],
    };
    moduleRegistry.register(devGalleryModule, ctx);
  }

  // 2. 非阻塞后台动态挂载 MF 2.0 远程微应用（内置 5s 超时防挂起 + 生产来源白名单校验，加载或降级后自动响应式更新）
  if (env.enableRemoteMf && env.remotes.length > 0) {
    for (const remote of env.remotes) {
      void moduleRegistry.registerRemote(remote, ctx, {
        timeoutMs: 5_000,
        allowedOrigins: env.allowedRemoteOrigins,
        enforceOriginPolicy: !import.meta.env.DEV || env.allowedRemoteOrigins.length > 0,
      });
    }
  }
}
