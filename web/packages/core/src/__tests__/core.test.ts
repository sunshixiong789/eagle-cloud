import { afterEach, describe, expect, it, vi } from 'vitest';
import { useAuthStore } from '../auth/auth-store';
import {
  buildOidcLogoutUrl,
  configureOAuthClient,
  exchangeAuthorizationCode,
} from '../auth/oauth-client';
import { createPkceChallenge, generateRandomString, preparePkceTransaction } from '../auth/pkce';
import { tokenStorage } from '../auth/token-storage';
import { resetRuntimeConfigForTest, resolveRuntimeConfig } from '../config/runtime-config';
import { EagleEventBus } from '../events/event-bus';
import { httpClient } from '../http/http-client';
import { fromSpringPage, toSpringPageQuery } from '../http/pagination';
import { EagleApiError } from '../http/types';
import { EagleModuleRegistry } from '../module/registry';
import { hasAnyRole, hasPermission, hasRole, isPlatformAdmin } from '../permission/rbac';
import { useLocaleStore } from '../store/locale-store';
import { eagleTelemetry } from '../telemetry/telemetry';
import { createTraceContext, extractTraceId, generateIdempotencyKey } from '../telemetry/trace';

afterEach(() => {
  vi.restoreAllMocks();
  resetRuntimeConfigForTest();
  tokenStorage.clear();
});

describe('@eagle/core foundation contracts', () => {
  it('converts 1-based AntD pagination to 0-based Spring Pageable and back', () => {
    expect(toSpringPageQuery(1, 20, 'createTime,desc')).toEqual({
      page: 0,
      size: 20,
      sort: 'createTime,desc',
    });
    expect(toSpringPageQuery(3, 15)).toEqual({ page: 2, size: 15 });

    const adapted = fromSpringPage({
      content: [{ id: 1 }, { id: 2 }],
      totalElements: 42,
      totalPages: 3,
      size: 20,
      number: 1,
      first: false,
      last: false,
      empty: false,
    });

    expect(adapted.items).toHaveLength(2);
    expect(adapted.pagination).toEqual({
      current: 2,
      pageSize: 20,
      total: 42,
    });

    // 兼容后端 StablePage<T> ({ items, page, size, total, totalPages })
    const adaptedStable = fromSpringPage({
      items: [{ id: 9 }],
      page: 0,
      size: 10,
      total: 1,
      totalPages: 1,
    });
    expect(adaptedStable.items).toEqual([{ id: 9 }]);
    expect(adaptedStable.pagination).toEqual({
      current: 1,
      pageSize: 10,
      total: 1,
    });
  });

  it('normalizes ROLE_ prefixes and aligns isPlatformAdmin with eagle-cloud multi-tenant rules', () => {
    expect(hasRole(['ROLE_admin'], 'admin')).toBe(true);
    expect(hasAnyRole(['ROLE_operator'], ['admin', 'operator'])).toBe(true);
    expect(isPlatformAdmin(['ROLE_admin'], false)).toBe(true);
    expect(isPlatformAdmin(['ROLE_admin'], true)).toBe(false);
    expect(isPlatformAdmin(['ROLE_super_admin'], true)).toBe(true);
    expect(hasPermission([], ['system:dict:write'], ['ROLE_super_admin'])).toBe(true);
    expect(hasPermission(['system:dict:view'], ['system:dict:write'], ['ROLE_operator'])).toBe(
      false,
    );
  });

  it('generates URL-safe PKCE verifier and S256 challenge', async () => {
    const verifier = generateRandomString(48);
    const challenge = await createPkceChallenge(verifier);
    expect(verifier).toMatch(/^[A-Za-z0-9_-]+$/);
    expect(challenge).toMatch(/^[A-Za-z0-9_-]+$/);
    expect(challenge).not.toBe(verifier);
  });

  it('orders module menus deterministically and isolates EventBus subscriptions', () => {
    const registry = new EagleModuleRegistry();
    const Dummy = () => null;
    registry.register({
      id: 'b-mod',
      name: 'B',
      source: 'local',
      version: '1.0.0',
      routes: [{ path: '/b', title: 'B', element: Dummy }],
      menus: [{ key: 'b', label: 'B', path: '/b', order: 20 }],
    });
    registry.register({
      id: 'a-mod',
      name: 'A',
      source: 'remote',
      version: '1.0.0',
      routes: [{ path: '/a', title: 'A', element: Dummy }],
      menus: [{ key: 'a', label: 'A', path: '/a', order: 10 }],
    });

    expect(registry.getAllMenus().map((m) => m.key)).toEqual(['a', 'b']);
    expect(registry.getAllRoutes()).toHaveLength(2);

    const bus = new EagleEventBus();
    const listener = vi.fn();
    const off = bus.on('tenant:switched', listener);
    bus.emit('tenant:switched', { tenantId: 'eagle-hq' });
    expect(listener).toHaveBeenCalledWith({ tenantId: 'eagle-hq' });
    off();
    bus.emit('tenant:switched', { tenantId: 'east-china' });
    expect(listener).toHaveBeenCalledTimes(1);
  });

  it('generates valid W3C traceparent and compliant ASCII Idempotency-Key', () => {
    const ctx = createTraceContext(true);
    expect(ctx.traceparent).toMatch(/^00-[0-9a-f]{32}-[0-9a-f]{16}-01$/);
    expect(extractTraceId(ctx.traceparent)).toBe(ctx.traceId);

    const key = generateIdempotencyKey('file');
    expect(key.length).toBeGreaterThanOrEqual(10);
    expect(key.length).toBeLessThanOrEqual(128);
    expect(key).toMatch(/^[!-~]+$/);
  });

  it('resolves runtime config with window.__EAGLE_RUNTIME_CONFIG__ taking precedence', () => {
    const cfg = resolveRuntimeConfig({
      gatewayUrl: 'http://localhost:8080',
      enableMock: true,
      enableAi: true,
    });
    expect(cfg.gatewayUrl).toBe('http://localhost:8080');
    expect(cfg.enableMock).toBe(true);
    expect(cfg.oauthClientId).toBe('eagleWeb');
  });

  it('injects Accept-Language, traceparent, Idempotency-Key, and enforces X-Tenant-Id guard', async () => {
    useLocaleStore.getState().setLocale('en-US');
    useAuthStore.getState().loginAsDevMock('operator');
    useAuthStore.getState().setSuperAdminOverrideTenant('other-tenant');

    let capturedHeaders: Headers | undefined;
    const mockFetch = vi.fn(async (_input: RequestInfo | URL, init?: RequestInit) => {
      capturedHeaders = new Headers(init?.headers);
      return new Response(JSON.stringify({ ok: true }), {
        status: 201,
        headers: {
          'content-type': 'application/json',
          Deprecation: 'true',
          Sunset: 'Wed, 31 Dec 2026 23:59:59 GMT',
        },
      });
    });
    vi.stubGlobal('fetch', mockFetch);

    const reported: unknown[] = [];
    const removeReporter = eagleTelemetry.addReporter({
      report: (evt) => reported.push(evt),
    });

    const res = await httpClient.requestWithMeta<{ ok: boolean }>('/system/api/demo', {
      method: 'POST',
      body: { name: 'test' },
      idempotencyKey: true,
    });

    removeReporter();

    expect(res.status).toBe(201);
    expect(res.data).toEqual({ ok: true });
    expect(capturedHeaders?.get('Accept-Language')).toBe('en-US');
    expect(capturedHeaders?.get('traceparent')).toMatch(/^00-[0-9a-f]{32}-[0-9a-f]{16}-01$/);
    expect(capturedHeaders?.get('Idempotency-Key')).toBeTruthy();
    // operator 非 ROLE_super_admin，严禁携带 X-Tenant-Id
    expect(capturedHeaders?.get('X-Tenant-Id')).toBeNull();
    expect(reported.some((e) => (e as { kind?: string }).kind === 'api-deprecation')).toBe(true);

    // 切回 zh-CN 避免影响后续用例
    useLocaleStore.getState().setLocale('zh-CN');
  });

  it('attaches fallback traceId on EagleApiError when server error omits X-Trace-Id', async () => {
    const mockFetch = vi.fn(async () => {
      return new Response(
        JSON.stringify({ status: 409, errorCode: 40011, message: 'Quota exceeded' }),
        {
          status: 409,
          headers: { 'content-type': 'application/json' },
        },
      );
    });
    vi.stubGlobal('fetch', mockFetch);

    await expect(httpClient.get('/system/api/files')).rejects.toMatchObject({
      name: 'EagleApiError',
      status: 409,
      errorCode: 40011,
    });

    try {
      await httpClient.get('/system/api/files');
    } catch (err) {
      expect(err).toBeInstanceOf(EagleApiError);
      expect((err as EagleApiError).traceId).toMatch(/^[0-9a-f]{32}$/);
    }
  });

  it('deduplicates concurrent exchangeAuthorizationCode calls under React StrictMode', async () => {
    const store = new Map<string, string>();
    vi.stubGlobal('sessionStorage', {
      getItem: (k: string) => store.get(k) ?? null,
      setItem: (k: string, v: string) => {
        store.set(k, v);
      },
      removeItem: (k: string) => {
        store.delete(k);
      },
    });

    const { state } = await preparePkceTransaction();
    const fetchSpy = vi.fn(async () => {
      return new Response(
        JSON.stringify({
          access_token: 'header.eyJzdWIiOiJhZG1pbiJ9.sig',
          refresh_token: 'ref-123',
          token_type: 'Bearer',
          expires_in: 3600,
        }),
        { status: 200, headers: { 'content-type': 'application/json' } },
      );
    });
    vi.stubGlobal('fetch', fetchSpy);

    const [first, second] = await Promise.all([
      exchangeAuthorizationCode('strict-mode-code-1', state),
      exchangeAuthorizationCode('strict-mode-code-1', state),
    ]);

    expect(fetchSpy).toHaveBeenCalledTimes(1);
    expect(first.accessToken).toBe('header.eyJzdWIiOiJhZG1pbiJ9.sig');
    expect(second.accessToken).toBe(first.accessToken);
  });

  it('defaults enableAi to false and resolves OAuth/tenant runtime options safely', () => {
    const defaults = resolveRuntimeConfig();
    expect(defaults.enableAi).toBe(false);
    expect(defaults.tenantEnabled).toBe(true);
    expect(defaults.oauthRedirectUri).toBe('');
    expect(defaults.oauthPostLogoutRedirectUri).toBe('');

    resetRuntimeConfigForTest();
    const custom = resolveRuntimeConfig({
      tenantEnabled: false,
      oauthRedirectUri: 'https://console.eagle.io/auth/callback',
      oauthPostLogoutRedirectUri: 'https://console.eagle.io/login',
    });
    expect(custom.tenantEnabled).toBe(false);
    expect(custom.oauthRedirectUri).toBe('https://console.eagle.io/auth/callback');
    expect(custom.oauthPostLogoutRedirectUri).toBe('https://console.eagle.io/login');
  });

  it('builds standard OIDC /connect/logout URL when idToken is present and falls back to /logout otherwise', () => {
    configureOAuthClient({
      authorizeBaseUrl: 'https://auth.eagle.io/',
      postLogoutRedirectUri: 'https://console.eagle.io/login',
    });

    const oidcUrl = buildOidcLogoutUrl('id-token-xyz');
    expect(oidcUrl).toBe(
      'https://auth.eagle.io/connect/logout?id_token_hint=id-token-xyz&post_logout_redirect_uri=https%3A%2F%2Fconsole.eagle.io%2Flogin',
    );
    expect(buildOidcLogoutUrl()).toBe('https://auth.eagle.io/logout');
  });

  it('aborts hung HTTP requests with EagleApiError(408) when timeoutMs elapses', async () => {
    const mockFetch = vi.fn((_input: RequestInfo | URL, init?: RequestInit) => {
      return new Promise<Response>((_resolve, reject) => {
        init?.signal?.addEventListener('abort', () => {
          reject(new DOMException('Aborted', 'AbortError'));
        });
      });
    });
    vi.stubGlobal('fetch', mockFetch);

    await expect(httpClient.get('/system/slow', { timeoutMs: 25 })).rejects.toMatchObject({
      name: 'EagleApiError',
      status: 408,
      path: '/system/slow',
    });
  });
});
