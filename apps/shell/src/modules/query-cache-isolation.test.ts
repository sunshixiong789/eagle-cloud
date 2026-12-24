import { eagleEventBus } from '@eagle/core';
import { QueryClient, QueryObserver } from '@tanstack/react-query';
import { describe, expect, it, vi } from 'vitest';
import { installQueryCacheIsolation } from './query-cache-isolation';

describe('P0-4: TanStack Query cache isolation on tenant switch and logout', () => {
  it('clears all cached queries on auth:logged-out so next user never sees stale data', () => {
    const queryClient = new QueryClient();
    queryClient.setQueryData(['system', 'users'], [{ id: 1, name: 'Old User' }]);
    queryClient.setQueryData(['system', 'dicts'], [{ id: 10, code: 'STATUS' }]);

    const uninstall = installQueryCacheIsolation(queryClient);
    eagleEventBus.emit('auth:logged-out', { reason: 'user-logout' });
    uninstall();

    expect(queryClient.getQueryData(['system', 'users'])).toBeUndefined();
    expect(queryClient.getQueryData(['system', 'dicts'])).toBeUndefined();
    expect(queryClient.getQueryCache().getAll()).toHaveLength(0);
  });

  it('evicts inactive queries and resets+refetches active queries on tenant:switched', async () => {
    const queryClient = new QueryClient({
      defaultOptions: {
        queries: {
          staleTime: 60_000,
          retry: false,
        },
      },
    });

    // 1. Inactive query cached under old tenant
    queryClient.setQueryData(['system', 'dicts'], [{ id: 1, tenant: 'eagle-hq' }]);

    // 2. Active query mounted in current view
    let activeTenant = 'eagle-hq';
    const fetchSpy = vi.fn(async () => ({ tenant: activeTenant, items: [`item-${activeTenant}`] }));
    const observer = new QueryObserver(queryClient, {
      queryKey: ['system', 'dashboard'],
      queryFn: fetchSpy,
    });
    const unsubscribeObserver = observer.subscribe(() => {});

    await vi.waitFor(() => {
      expect(observer.getCurrentResult().data).toEqual({
        tenant: 'eagle-hq',
        items: ['item-eagle-hq'],
      });
    });

    const uninstall = installQueryCacheIsolation(queryClient);

    // Switch tenant and emit event
    activeTenant = 'east-china';
    eagleEventBus.emit('tenant:switched', { tenantId: 'east-china' });

    // Inactive old-tenant cache must be immediately removed
    expect(queryClient.getQueryData(['system', 'dicts'])).toBeUndefined();

    // Active query must refetch fresh data for the new tenant
    await vi.waitFor(() => {
      expect(observer.getCurrentResult().data).toEqual({
        tenant: 'east-china',
        items: ['item-east-china'],
      });
    });
    expect(fetchSpy).toHaveBeenCalledTimes(2);

    unsubscribeObserver();
    uninstall();
  });
});
