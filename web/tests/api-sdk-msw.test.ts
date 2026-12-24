import { dashboardApi, dictApi, messageApi, tenantApi } from '@eagle/api-sdk';
import {
  configureHttpClient,
  registerLocaleMessages,
  useAuthStore,
  useLocaleStore,
} from '@eagle/core';
import { resetMockHandlersState } from '@eagle/mocks/handlers';
import { mockServer } from '@eagle/mocks/server';
import { afterAll, afterEach, beforeAll, describe, expect, it } from 'vitest';

beforeAll(() => {
  configureHttpClient({ baseUrl: 'http://localhost:8080' });
  mockServer.listen();
});

afterEach(() => {
  mockServer.resetHandlers();
  resetMockHandlersState();
});

afterAll(() => {
  mockServer.close();
});

describe('P1.2: i18next upgrade & MSW network-level API mocking', () => {
  it('supports i18next variable interpolation and dynamic module locale registration', () => {
    registerLocaleMessages('zh-CN', { 'demo.greeting': '你好，{{name}}！' });
    registerLocaleMessages('en-US', { 'demo.greeting': 'Hello, {{name}}!' });

    useLocaleStore.getState().setLocale('zh-CN');
    expect(useLocaleStore.getState().t('demo.greeting', { name: 'Eagle' })).toBe('你好，Eagle！');

    useLocaleStore.getState().setLocale('en-US');
    expect(useLocaleStore.getState().t('demo.greeting', { name: 'Eagle' })).toBe('Hello, Eagle!');
    useLocaleStore.getState().setLocale('zh-CN');
  });

  it('intercepts pure @eagle/api-sdk HTTP calls via MSW without inline mock flags', async () => {
    useAuthStore.getState().loginAsDevMock('super_admin');

    const stats = await dashboardApi.getStats();
    expect(stats.userCount).toBe(1284);

    const dicts = await dictApi.queryDicts({ page: 0, size: 2 });
    expect(dicts.content).toHaveLength(2);
    expect(dicts.totalElements).toBe(4);

    const tenants = await tenantApi.listMyTenants();
    expect(tenants.find((t) => t.current)?.tenantId).toBe('eagle-hq');

    const unreadBefore = await messageApi.unreadCount();
    expect(unreadBefore.count).toBe(2);
    await messageApi.markAllRead();
    const unreadAfter = await messageApi.unreadCount();
    expect(unreadAfter.count).toBe(0);
  });
});
