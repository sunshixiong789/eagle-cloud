// @vitest-environment happy-dom
import {
  configureHttpClient,
  resetRuntimeConfigForTest,
  resolveRuntimeConfig,
  tokenStorage,
  useAuthStore,
} from '@eagle/core';
import { resetMockHandlersState } from '@eagle/mocks/handlers';
import { mockServer } from '@eagle/mocks/server';
import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterAll, afterEach, beforeAll, describe, expect, it } from 'vitest';
import { LoginPage } from '../../apps/shell/src/pages/LoginPage';
import { renderWithProviders } from '../setup/render-with-providers';

beforeAll(() => {
  configureHttpClient({ baseUrl: '' });
  mockServer.listen();
});

afterEach(() => {
  mockServer.resetHandlers();
  resetMockHandlersState();
  resetRuntimeConfigForTest();
  tokenStorage.clear();
  useAuthStore.setState({
    initialized: false,
    authenticated: false,
    mockMode: false,
    tenantEnabled: true,
    user: null,
    tenants: [],
    superAdminOverrideTenantId: null,
  });
});

afterAll(() => {
  mockServer.close();
});

describe('Slice Interaction Test: LoginPage (SMS Code Send + Validation)', () => {
  it('validates phone format before calling POST /sms/code and starts 60s cooldown on success', async () => {
    resolveRuntimeConfig({ enableMock: true });
    const user = userEvent.setup();

    renderWithProviders(<LoginPage />, { initialEntries: ['/login'] });

    await user.click(screen.getByRole('tab', { name: '短信验证码登录' }));

    const phoneInput = await screen.findByPlaceholderText('13800001234');
    await user.type(phoneInput, '12345');
    await user.click(screen.getByRole('button', { name: '发送验证码' }));

    expect(await screen.findByText('请输入有效的 11 位手机号')).toBeInTheDocument();

    await user.clear(phoneInput);
    await user.type(phoneInput, '13800001234');
    await user.click(screen.getByRole('button', { name: '发送验证码' }));

    await waitFor(() => {
      const btn = screen.getByRole('button', { name: /\d+s 后重发/ });
      expect(btn).toBeDisabled();
    });
  });
});
