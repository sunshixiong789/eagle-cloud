import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import {
  announcementApi,
  dashboardApi,
  dictApi,
  fileApi,
  logApi,
  roleApi,
  tenantApi,
  userApi,
} from '@eagle/api-sdk';
import { configureHttpClient, EagleModuleRegistry } from '@eagle/core';
import { afterEach, describe, expect, it, vi } from 'vitest';

const rootDir = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');

afterEach(() => {
  vi.restoreAllMocks();
});

describe('Perf-1: Non-blocking MF remote loading with timeout and reactive registry', () => {
  it('notifies subscribers and increments version on register/clear and degrades hanging remotes after timeoutMs', async () => {
    const registry = new EagleModuleRegistry();
    const notifications: number[] = [];
    const unsubscribe = registry.subscribe(() => {
      notifications.push(registry.getVersion());
    });

    const Dummy = () => null;
    registry.register({
      id: 'local-demo',
      name: 'Local Demo',
      source: 'local',
      version: '1.0.0',
      routes: [{ path: '/demo', title: 'Demo', element: Dummy }],
      menus: [{ key: 'demo', label: 'Demo', path: '/demo' }],
    });
    expect(notifications).toHaveLength(1);

    // Simulate a hanging MF remote that never resolves
    const neverResolve = new Promise<never>(() => {});
    const fakeMfInstance = {
      registerRemotes: vi.fn(),
      loadRemote: vi.fn(() => neverResolve),
    };
    (registry as unknown as { mfInstance: unknown }).mfInstance = fakeMfInstance;

    const start = Date.now();
    const loaded = await registry.registerRemote(
      {
        mfName: 'slow_remote',
        entry: 'http://localhost:3999/mf-manifest.json',
        displayName: 'Slow Remote',
      },
      undefined,
      { timeoutMs: 40 },
    );
    const elapsed = Date.now() - start;

    expect(loaded).toBeNull();
    expect(elapsed).toBeLessThan(500);
    expect(registry.getFailures()).toHaveLength(1);
    expect(registry.getFailures()[0]?.reason).toContain('timed out');
    expect(notifications).toHaveLength(2);

    unsubscribe();
  });

  it('mounts shell without awaiting remote MF loading and subscribes to moduleRegistry reactively', () => {
    const bootstrapModules = fs.readFileSync(
      path.join(rootDir, 'apps/shell/src/modules/bootstrap-modules.ts'),
      'utf8',
    );
    expect(bootstrapModules).not.toContain(
      'await Promise.all(env.remotes.map((remote) => moduleRegistry.registerRemote(remote, ctx)))',
    );

    const bootstrapTsx = fs.readFileSync(
      path.join(rootDir, 'apps/shell/src/bootstrap.tsx'),
      'utf8',
    );
    expect(bootstrapTsx).toContain('useSyncExternalStore');

    const mainLayout = fs.readFileSync(
      path.join(rootDir, 'apps/shell/src/layout/MainLayout.tsx'),
      'utf8',
    );
    expect(mainLayout).toContain('useSyncExternalStore');
  });
});

describe('Perf-2: AI streaming smoothness (memoized messages & debounced GPT-Vis)', () => {
  it('memoizes individual chat message items in EagleCopilotPanel and debounces GptVisBlock redraws', () => {
    const panel = fs.readFileSync(
      path.join(rootDir, 'packages/ai/src/components/EagleCopilotPanel.tsx'),
      'utf8',
    );
    expect(panel).toContain('memo(');

    const gptVis = fs.readFileSync(
      path.join(rootDir, 'packages/ai/src/components/GptVisBlock.tsx'),
      'utf8',
    );
    expect(gptVis).toContain('debounceMs');
    expect(gptVis).toContain('setTimeout');
    expect(gptVis).toContain('clearTimeout');
  });
});

describe('Perf-3: List pagination keepPreviousData, lazy role options, and AbortSignal forwarding', () => {
  it('forwards AbortSignal through @eagle/api-sdk query methods into fetch', async () => {
    configureHttpClient({ baseUrl: 'http://localhost:8080' });
    const capturedAbortPropagation: boolean[] = [];
    let activeController = new AbortController();
    vi.stubGlobal(
      'fetch',
      vi.fn(async (_input: RequestInfo | URL, init?: RequestInit) => {
        const sig = init?.signal;
        const beforeAbort = Boolean(sig && !sig.aborted);
        activeController.abort('test-cancel');
        const afterAbort = Boolean(sig?.aborted);
        capturedAbortPropagation.push(beforeAbort && afterAbort);
        return new Response(JSON.stringify({ content: [], totalElements: 0 }), {
          status: 200,
          headers: { 'content-type': 'application/json' },
        });
      }),
    );

    const calls: Array<(signal: AbortSignal) => Promise<unknown>> = [
      (s) => userApi.queryUsers({ page: 0, size: 10 }, s),
      (s) => roleApi.queryRoles({ page: 0, size: 10 }, s),
      (s) => dictApi.queryDicts({ page: 0, size: 10 }, s),
      (s) => logApi.queryLogs({ page: 0, size: 10 }, s),
      (s) => fileApi.queryPage({ page: 0, size: 10 }, s),
      (s) => announcementApi.listAdmin({ page: 0, size: 10 }, s),
      (s) => tenantApi.listTenants({ page: 0, size: 10 }, s),
      (s) => dashboardApi.getStats(s),
    ];

    for (const runCall of calls) {
      activeController = new AbortController();
      await runCall(activeController.signal);
    }

    expect(capturedAbortPropagation).toHaveLength(8);
    expect(capturedAbortPropagation.every(Boolean)).toBe(true);
  });

  it('uses keepPreviousData and forwards queryFn signal across paginated system pages, and lazily fetches roles in UsersPage', () => {
    const paginatedPages = [
      'modules/system/src/features/users/UsersPage.tsx',
      'modules/system/src/features/roles/RolesPage.tsx',
      'modules/system/src/features/dicts/DictManagementPage.tsx',
      'modules/system/src/features/audit-logs/AuditLogsPage.tsx',
      'modules/system/src/features/files/FilesPage.tsx',
      'modules/system/src/features/announcements/AnnouncementsPage.tsx',
      'modules/system/src/features/tenants/TenantOverviewPage.tsx',
    ];

    for (const relPath of paginatedPages) {
      const src = fs.readFileSync(path.join(rootDir, relPath), 'utf8');
      expect(src, `${relPath} should use keepPreviousData`).toContain('keepPreviousData');
      expect(src, `${relPath} should forward AbortSignal from queryFn`).toContain('{ signal }');
    }

    const usersPage = fs.readFileSync(
      path.join(rootDir, 'modules/system/src/features/users/UsersPage.tsx'),
      'utf8',
    );
    expect(usersPage).toContain('enabled: Boolean(assignTarget)');
  });
});
