import type { IncomingMessage } from 'node:http';

/**
 * Eagle Cloud 前端共享构建预设：
 * 1. 对齐 eagle-gateway-service 的开发期代理路由表（含 /system/ws-stomp WebSocket 代理）
 *    并对浏览器 HTML 导航请求（Accept: text/html）自动放行回退 SPA `/index.html`，
 *    防止刷新 `/login`、`/auth/callback`、`/system/*` 时被代理劫持返回 404/504
 * 2. 统一 Module Federation 2.0 单例共享依赖配置，防止跨微模块重复实例化 React / Router / Zustand / AntD
 */

export interface ProxyRule {
  target: string;
  changeOrigin: boolean;
  ws?: boolean;
  bypass?: (req: IncomingMessage) => string | undefined | false;
}

function bypassHtmlNavigation(req: IncomingMessage): string | undefined {
  const accept = req.headers.accept ?? '';
  if (req.method === 'GET' && accept.includes('text/html')) {
    return '/index.html';
  }
  return undefined;
}

export function createEagleGatewayProxy(
  gatewayUrl = process.env.PUBLIC_GATEWAY_URL || 'http://localhost:8080',
): Record<string, ProxyRule> {
  return {
    '/oauth2': { target: gatewayUrl, changeOrigin: true },
    '/.well-known': { target: gatewayUrl, changeOrigin: true },
    '/userinfo': { target: gatewayUrl, changeOrigin: true },
    '/logout': { target: gatewayUrl, changeOrigin: true },
    '/connect': { target: gatewayUrl, changeOrigin: true },
    '/login': { target: gatewayUrl, changeOrigin: true, bypass: bypassHtmlNavigation },
    '/accounts': { target: gatewayUrl, changeOrigin: true },
    '/sms': { target: gatewayUrl, changeOrigin: true },
    '/auth': { target: gatewayUrl, changeOrigin: true, bypass: bypassHtmlNavigation },
    '/system/ws-stomp': { target: gatewayUrl, changeOrigin: true, ws: true },
    '/system': { target: gatewayUrl, changeOrigin: true, bypass: bypassHtmlNavigation },
    '/v3/api-docs': { target: gatewayUrl, changeOrigin: true },
  };
}

export interface SharedModuleConfig {
  singleton: boolean;
  eager?: boolean;
  requiredVersion?: string | false;
}

/**
 * MF 2.0 全站单例共享依赖清单：
 * - React / ReactDOM / React Router / TanStack Query / Zustand / AntD / @eagle/core 必须保持单例，
 *   确保主基座与远程微模块共享同一套 AuthStore、QueryClient、Theme Context 与路由实例。
 * - 注意：无状态图标包 `@ant-design/icons` 刻意不列入 shared，以允许各应用按需 Tree-Shaking
 *   （避免将 800+ 全量图标约 2MB 强行打入首屏共享块）。
 */
export function createEagleMfShared(eager = false): Record<string, SharedModuleConfig> {
  return {
    react: { singleton: true, eager, requiredVersion: '^19.0.0' },
    'react-dom': { singleton: true, eager, requiredVersion: '^19.0.0' },
    'react-router': { singleton: true, eager, requiredVersion: '^8.0.0' },
    '@tanstack/react-query': { singleton: true, eager, requiredVersion: '^5.0.0' },
    zustand: { singleton: true, eager, requiredVersion: '^5.0.0' },
    antd: { singleton: true, eager, requiredVersion: '^6.0.0' },
    '@ant-design/cssinjs': { singleton: true, eager, requiredVersion: '^2.0.0' },
    '@eagle/core': { singleton: true, eager, requiredVersion: false },
    '@eagle/api-sdk': { singleton: true, eager, requiredVersion: false },
    '@eagle/ui': { singleton: true, eager, requiredVersion: false },
    '@eagle/ai': { singleton: true, eager, requiredVersion: false },
    i18next: { singleton: true, eager, requiredVersion: '^27.0.0' },
    'react-i18next': { singleton: true, eager, requiredVersion: '^18.0.0' },
  };
}
