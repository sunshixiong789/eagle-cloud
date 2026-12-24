// @vitest-environment happy-dom
import { configureHttpClient, tokenStorage, useAuthStore } from '@eagle/core';
import { resetMockHandlersState } from '@eagle/mocks/handlers';
import { mockServer } from '@eagle/mocks/server';
import { screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterAll, afterEach, beforeAll, describe, expect, it } from 'vitest';
import { UsersPage } from '../../modules/system/src/features/users/UsersPage';
import { renderWithProviders } from '../setup/render-with-providers';

beforeAll(() => {
  configureHttpClient({ baseUrl: '' });
  mockServer.listen();
});

afterEach(() => {
  mockServer.resetHandlers();
  resetMockHandlersState();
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

describe('Slice Interaction Test: UsersPage (MSW + RBAC + Zod FormDrawer)', () => {
  it('loads users from MSW, filters by keyword, and resets cleanly', async () => {
    useAuthStore.getState().loginAsDevMock('super_admin');
    const user = userEvent.setup();

    renderWithProviders(<UsersPage />, { initialEntries: ['/system/users'] });

    expect(await screen.findByText('super_admin')).toBeInTheDocument();
    expect(screen.getByText('ops_zhang')).toBeInTheDocument();
    expect(screen.getByText('finance_li')).toBeInTheDocument();

    const searchInput = screen.getByPlaceholderText('按用户名或姓名检索');
    await user.type(searchInput, 'ops_zhang');
    await user.click(screen.getByRole('button', { name: /查\s*询/ }));

    await waitFor(() => {
      expect(screen.getByText('ops_zhang')).toBeInTheDocument();
      expect(screen.queryByText('finance_li')).not.toBeInTheDocument();
    });

    await user.click(screen.getByRole('button', { name: /重\s*置/ }));
    expect(await screen.findByText('finance_li')).toBeInTheDocument();
  });

  it('enforces Zod validation and creates a new account via FormDrawer', async () => {
    useAuthStore.getState().loginAsDevMock('super_admin');
    const user = userEvent.setup();

    renderWithProviders(<UsersPage />, { initialEntries: ['/system/users'] });
    expect(await screen.findByText('super_admin')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: /新建账号/ }));
    expect(await screen.findByRole('button', { name: '确认创建' })).toBeInTheDocument();

    // 空表单提交应触发 Zod 校验错误，阻断非法请求
    await user.click(screen.getByRole('button', { name: '确认创建' }));
    expect(await screen.findByText(/用户名至少 3 个字符/)).toBeInTheDocument();

    await user.type(screen.getByPlaceholderText('例如：zhangsan'), 'slice_tester');
    await user.type(screen.getByPlaceholderText('至少 6 位'), 'StrongPass123');
    await user.type(screen.getByPlaceholderText('例如：张三'), '切片测试员');

    await user.click(screen.getByRole('button', { name: '确认创建' }));

    await waitFor(() => {
      expect(screen.getByText('slice_tester')).toBeInTheDocument();
    });
  });

  it('hides platformAdminOnly freeze action for non-super_admin operator', async () => {
    useAuthStore.getState().loginAsDevMock('operator');

    renderWithProviders(<UsersPage />, { initialEntries: ['/system/users'] });
    expect(await screen.findByText('super_admin')).toBeInTheDocument();

    // 分配角色按钮对当前页面可见，但平台超管专属「冻结」按钮受 AuthGuard 隐藏
    expect(screen.getAllByRole('button', { name: /分配角色/ }).length).toBeGreaterThan(0);
    expect(screen.queryByRole('button', { name: /冻\s*结/ })).not.toBeInTheDocument();
  });
});
