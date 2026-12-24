import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { createEagleAuthorizedFetch } from '@eagle/ai';
import {
  configureOAuthClient,
  eagleEventBus,
  installAuthCrossTabSync,
  stopTokenAutoRefresh,
  tokenStorage,
  useAuthStore,
} from '@eagle/core';
import { afterEach, describe, expect, it, vi } from 'vitest';

const rootDir = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');

function makeJwt(payload: Record<string, unknown>): string {
  const header = Buffer.from(JSON.stringify({ alg: 'RS256', typ: 'JWT' })).toString('base64url');
  const body = Buffer.from(JSON.stringify(payload)).toString('base64url');
  return `${header}.${body}.sig`;
}

afterEach(() => {
  stopTokenAutoRefresh();
  vi.useRealTimers();
  vi.restoreAllMocks();
  tokenStorage.clear();
  useAuthStore.setState({
    initialized: false,
    authenticated: false,
    mockMode: false,
    user: null,
    tenants: [],
    superAdminOverrideTenantId: null,
  });
});

describe('P0-1: Nginx security headers inheritance across all locations', () => {
  it('defines a shared security-headers template rendered by entrypoint and copied by Dockerfile', () => {
    const templatePath = path.join(rootDir, 'deploy/docker/security-headers.conf.template');
    expect(fs.existsSync(templatePath)).toBe(true);

    const headersTpl = fs.readFileSync(templatePath, 'utf8');
    expect(headersTpl).toContain('Content-Security-Policy');
    expect(headersTpl).toContain('X-Content-Type-Options "nosniff" always;');
    expect(headersTpl).toContain('X-Frame-Options "DENY" always;');
    expect(headersTpl).toContain('Referrer-Policy "strict-origin-when-cross-origin" always;');
    expect(headersTpl).toContain('Permissions-Policy');
    expect(headersTpl).toContain('Cross-Origin-Opener-Policy');
    expect(headersTpl).toContain('Cross-Origin-Resource-Policy');

    const entrypoint = fs.readFileSync(path.join(rootDir, 'deploy/docker/entrypoint.sh'), 'utf8');
    expect(entrypoint).toContain('security-headers.conf.template');
    expect(entrypoint).toContain('/etc/nginx/conf.d/security-headers.inc');

    const dockerfile = fs.readFileSync(path.join(rootDir, 'deploy/docker/Dockerfile'), 'utf8');
    expect(dockerfile).toContain('deploy/docker/security-headers.conf.template');
  });

  it('includes security-headers.inc in server block and every location block that sets add_header', () => {
    const nginxTpl = fs.readFileSync(
      path.join(rootDir, 'deploy/docker/nginx.conf.template'),
      'utf8',
    );
    expect(nginxTpl).toContain('include /etc/nginx/conf.d/security-headers.inc;');

    const locationBlocks = nginxTpl.match(/location\s+[^{]+\{[\s\S]*?\n\s*\}/g) ?? [];
    expect(locationBlocks.length).toBeGreaterThan(0);

    for (const block of locationBlocks) {
      if (block.includes('add_header')) {
        expect(block).toContain('include /etc/nginx/conf.d/security-headers.inc;');
      }
    }
  });
});

describe('P0-2: Production build excludes MSW mocks and rejects mock tokens', () => {
  it('rejects and clears mock.* tokens during hydrate when mock mode is disabled', async () => {
    tokenStorage.set({
      accessToken: 'mock.super_admin.eagle-hq',
      refreshToken: 'mock.refresh',
      expiresAt: Date.now() + 60_000,
    });

    await useAuthStore.getState().hydrate(false);

    expect(useAuthStore.getState().authenticated).toBe(false);
    expect(useAuthStore.getState().mockMode).toBe(false);
    expect(useAuthStore.getState().user).toBeNull();
    expect(tokenStorage.get()).toBeNull();
  });

  it('guards MSW dynamic import and Dev Mock UI behind import.meta.env.DEV and strips mockServiceWorker on build', () => {
    const bootstrapModules = fs.readFileSync(
      path.join(rootDir, 'apps/shell/src/modules/bootstrap-modules.ts'),
      'utf8',
    );
    expect(bootstrapModules).toContain('import.meta.env.DEV');
    expect(bootstrapModules).not.toContain(
      "enableMock: (import.meta.env.PUBLIC_ENABLE_MOCK ?? 'true') === 'true'",
    );

    const loginPage = fs.readFileSync(
      path.join(rootDir, 'apps/shell/src/pages/LoginPage.tsx'),
      'utf8',
    );
    expect(loginPage).toContain('import.meta.env.DEV && enableMock');

    const shellRsbuild = fs.readFileSync(
      path.join(rootDir, 'apps/shell/rsbuild.config.ts'),
      'utf8',
    );
    expect(shellRsbuild).toContain('mockServiceWorker.js');
  });
});

describe('P0-3: Cross-tab tenant switch and token refresh synchronization', () => {
  it('syncs both TokenSnapshot and cropped JWT roles when another tab switches tenant', async () => {
    const oldJwt = makeJwt({
      sub: 'alice',
      user_id: '101',
      tenant_id: 'eagle-hq',
      roles: ['ROLE_admin'],
    });
    const newJwt = makeJwt({
      sub: 'alice',
      user_id: '101',
      tenant_id: 'east-china',
      roles: ['ROLE_operator'],
    });

    tokenStorage.set({
      accessToken: oldJwt,
      refreshToken: 'ref-old',
      expiresAt: Date.now() + 600_000,
    });
    await useAuthStore.getState().hydrate(false);

    const switchedEvents: string[] = [];
    const offEvent = eagleEventBus.on('tenant:switched', (e) => switchedEvents.push(e.tenantId));
    const offSync = installAuthCrossTabSync();

    const peerChannel = new BroadcastChannel('eagle.auth.sync');
    peerChannel.postMessage({
      type: 'auth:tenant-switched',
      senderId: 'peer-tab-1',
      tenantId: 'east-china',
      snapshot: {
        accessToken: newJwt,
        refreshToken: 'ref-new',
        expiresAt: Date.now() + 600_000,
      },
    });

    await new Promise((resolve) => setTimeout(resolve, 30));

    peerChannel.close();
    offSync();
    offEvent();

    expect(tokenStorage.get()?.accessToken).toBe(newJwt);
    expect(tokenStorage.get()?.refreshToken).toBe('ref-new');
    expect(useAuthStore.getState().user?.tenantId).toBe('east-china');
    expect(useAuthStore.getState().user?.roles).toEqual(['ROLE_operator']);
    expect(switchedEvents).toEqual(['east-china']);
  });

  it('fails closed (clears session) instead of leaving mismatched JWT when tenant-switched lacks snapshot', async () => {
    const oldJwt = makeJwt({
      sub: 'alice',
      user_id: '101',
      tenant_id: 'eagle-hq',
      roles: ['ROLE_admin'],
    });

    tokenStorage.set({
      accessToken: oldJwt,
      refreshToken: 'ref-old',
      expiresAt: Date.now() + 600_000,
    });
    await useAuthStore.getState().hydrate(false);

    const offSync = installAuthCrossTabSync();
    const peerChannel = new BroadcastChannel('eagle.auth.sync');
    peerChannel.postMessage({
      type: 'auth:tenant-switched',
      senderId: 'peer-tab-legacy',
      tenantId: 'east-china',
    });

    await new Promise((resolve) => setTimeout(resolve, 30));

    peerChannel.close();
    offSync();

    expect(useAuthStore.getState().authenticated).toBe(false);
    expect(useAuthStore.getState().user).toBeNull();
    expect(tokenStorage.get()).toBeNull();
  });

  it('syncs rotated tokens into tokenStorage on cross-tab auth:token-refreshed', async () => {
    const oldJwt = makeJwt({ sub: 'alice', tenant_id: 'eagle-hq', roles: ['ROLE_admin'] });
    const refreshedJwt = makeJwt({ sub: 'alice', tenant_id: 'eagle-hq', roles: ['ROLE_admin'] });

    tokenStorage.set({
      accessToken: oldJwt,
      refreshToken: 'ref-v1',
      expiresAt: Date.now() + 60_000,
    });
    await useAuthStore.getState().hydrate(false);

    const offSync = installAuthCrossTabSync();
    const peerChannel = new BroadcastChannel('eagle.auth.sync');
    peerChannel.postMessage({
      type: 'auth:token-refreshed',
      senderId: 'peer-tab-2',
      snapshot: {
        accessToken: refreshedJwt,
        refreshToken: 'ref-v2',
        expiresAt: Date.now() + 3_600_000,
      },
    });

    await new Promise((resolve) => setTimeout(resolve, 30));

    peerChannel.close();
    offSync();

    expect(tokenStorage.get()?.accessToken).toBe(refreshedJwt);
    expect(tokenStorage.get()?.refreshToken).toBe('ref-v2');
  });
});

describe('P0-5: Token renewal across hydrate, proactive timer, STOMP reconnect, and AI transport', () => {
  it('refreshes expired access token via refresh_token during hydrate instead of logging out', async () => {
    configureOAuthClient({ baseUrl: 'http://localhost:8080', clientId: 'eagleWeb' });
    const expiredJwt = makeJwt({ sub: 'alice', tenant_id: 'eagle-hq', roles: ['ROLE_admin'] });
    const renewedJwt = makeJwt({ sub: 'alice', tenant_id: 'eagle-hq', roles: ['ROLE_admin'] });

    tokenStorage.set({
      accessToken: expiredJwt,
      refreshToken: 'ref-valid',
      expiresAt: Date.now() - 5_000,
    });

    const fetchSpy = vi.fn(async () => {
      return new Response(
        JSON.stringify({
          access_token: renewedJwt,
          refresh_token: 'ref-rotated',
          token_type: 'Bearer',
          expires_in: 3600,
        }),
        { status: 200, headers: { 'content-type': 'application/json' } },
      );
    });
    vi.stubGlobal('fetch', fetchSpy);

    await useAuthStore.getState().hydrate(false);

    expect(fetchSpy).toHaveBeenCalledTimes(1);
    expect(useAuthStore.getState().authenticated).toBe(true);
    expect(useAuthStore.getState().user?.username).toBe('alice');
    expect(tokenStorage.get()?.accessToken).toBe(renewedJwt);
    expect(tokenStorage.get()?.refreshToken).toBe('ref-rotated');
  });

  it('proactively refreshes access token before expiry via scheduled timer', async () => {
    vi.useFakeTimers();
    configureOAuthClient({ baseUrl: 'http://localhost:8080', clientId: 'eagleWeb' });
    const initialJwt = makeJwt({ sub: 'bob', tenant_id: 'eagle-hq', roles: ['ROLE_operator'] });
    const refreshedJwt = makeJwt({ sub: 'bob', tenant_id: 'eagle-hq', roles: ['ROLE_operator'] });

    // Token expires in 65s; proactive refresh fires 60s before expiry (after ~5s)
    tokenStorage.set({
      accessToken: initialJwt,
      refreshToken: 'ref-proactive-1',
      expiresAt: Date.now() + 65_000,
    });

    const fetchSpy = vi.fn(async () => {
      return new Response(
        JSON.stringify({
          access_token: refreshedJwt,
          refresh_token: 'ref-proactive-2',
          token_type: 'Bearer',
          expires_in: 3600,
        }),
        { status: 200, headers: { 'content-type': 'application/json' } },
      );
    });
    vi.stubGlobal('fetch', fetchSpy);

    await useAuthStore.getState().hydrate(false);
    expect(fetchSpy).not.toHaveBeenCalled();

    await vi.advanceTimersByTimeAsync(6_000);

    expect(fetchSpy).toHaveBeenCalledTimes(1);
    expect(tokenStorage.get()?.accessToken).toBe(refreshedJwt);
    expect(tokenStorage.get()?.refreshToken).toBe('ref-proactive-2');
  });

  it('refreshes token and retries once when AI chat transport receives HTTP 401', async () => {
    configureOAuthClient({ baseUrl: 'http://localhost:8080', clientId: 'eagleWeb' });
    const oldJwt = makeJwt({ sub: 'alice', tenant_id: 'eagle-hq', roles: ['ROLE_admin'] });
    const newJwt = makeJwt({ sub: 'alice', tenant_id: 'eagle-hq', roles: ['ROLE_admin'] });

    tokenStorage.set({
      accessToken: oldJwt,
      refreshToken: 'ref-ai-1',
      expiresAt: Date.now() + 600_000,
    });

    const authHeadersSeen: Array<string | null> = [];
    const baseFetch = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = typeof input === 'string' ? input : input.toString();
      if (url.includes('/oauth2/token')) {
        return new Response(
          JSON.stringify({
            access_token: newJwt,
            refresh_token: 'ref-ai-2',
            token_type: 'Bearer',
            expires_in: 3600,
          }),
          { status: 200, headers: { 'content-type': 'application/json' } },
        );
      }

      const headers = new Headers(init?.headers);
      authHeadersSeen.push(headers.get('Authorization'));
      if (authHeadersSeen.length === 1) {
        return new Response(JSON.stringify({ message: 'Unauthorized' }), { status: 401 });
      }
      return new Response('data: ok\n\n', {
        status: 200,
        headers: { 'content-type': 'text/event-stream' },
      });
    });

    vi.stubGlobal('fetch', baseFetch);
    const aiFetch = createEagleAuthorizedFetch(baseFetch);
    const res = await aiFetch('http://localhost:8080/system/api/ai/chat', {
      method: 'POST',
      headers: { Authorization: `Bearer ${oldJwt}` },
      body: JSON.stringify({ messages: [] }),
    });

    expect(res.status).toBe(200);
    expect(authHeadersSeen).toEqual([`Bearer ${oldJwt}`, `Bearer ${newJwt}`]);
    expect(tokenStorage.get()?.accessToken).toBe(newJwt);
  });
});

describe('P0-6: Playwright visual regression platform isolation & CI separation', () => {
  it('isolates Playwright snapshot paths by {platform} and separates smoke from visual tests', () => {
    const pwConfig = fs.readFileSync(path.join(rootDir, 'playwright.config.ts'), 'utf8');
    expect(pwConfig).toContain('{platform}');

    const pkg = JSON.parse(fs.readFileSync(path.join(rootDir, 'package.json'), 'utf8')) as {
      scripts?: Record<string, string>;
    };
    expect(pkg.scripts?.['test:e2e']).toContain('e2e/smoke.spec.ts');
    expect(pkg.scripts?.['test:visual']).toContain('e2e/visual-regression.spec.ts');

    // Legacy un-platformed snapshot directory should be migrated under darwin/
    expect(fs.existsSync(path.join(rootDir, 'e2e/__snapshots__/visual-regression.spec.ts'))).toBe(
      false,
    );
  });
});

describe('P0-7: Docker build context hygiene (.dockerignore & .npmrc)', () => {
  it('provides .dockerignore excluding host node_modules/dist/.git/.env and copies .npmrc in Dockerfile', () => {
    const dockerignorePath = path.join(rootDir, '.dockerignore');
    expect(fs.existsSync(dockerignorePath)).toBe(true);

    const ignoreContent = fs.readFileSync(dockerignorePath, 'utf8');
    for (const pattern of [
      'node_modules',
      '**/node_modules',
      'dist',
      '**/dist',
      '.git',
      '.turbo',
      '.env',
    ]) {
      expect(ignoreContent).toContain(pattern);
    }

    const dockerfile = fs.readFileSync(path.join(rootDir, 'deploy/docker/Dockerfile'), 'utf8');
    expect(dockerfile).toContain('.npmrc');
  });
});
