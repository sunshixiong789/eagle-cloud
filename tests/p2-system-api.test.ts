import {
  accountApi,
  announcementApi,
  fileApi,
  logApi,
  roleApi,
  tenantApi,
  userApi,
} from '@eagle/api-sdk';
import { configureHttpClient, useAuthStore } from '@eagle/core';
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

describe('Phase 2: System Management 9-module SDK contracts via MSW', () => {
  it('supports user query, role assignment, account creation, and profile update', async () => {
    useAuthStore.getState().loginAsDevMock('super_admin');

    const users = await userApi.queryUsers({ page: 0, size: 10 });
    expect(users.content.length).toBeGreaterThanOrEqual(3);

    const created = await accountApi.createAccount({
      username: 'new_engineer',
      password: 'Password123!',
      name: '新工程师',
    });
    expect(created.accountId).toBeGreaterThan(0);

    await userApi.assignRoles(created.accountId, [2, 3]);
    const assigned = await userApi.getUserRoles(created.accountId);
    expect(assigned.map((r) => r.id)).toEqual([2, 3]);

    const me = await userApi.updateMe({ nickname: '架构师' });
    expect(me.nickname).toBe('架构师');
  });

  it('enforces backend 409 (20020) referenced-role deletion guard and allows deleting unused roles', async () => {
    useAuthStore.getState().loginAsDevMock('super_admin');

    // Role #2 被租户成员引用，应返回 409 (20020)
    await expect(roleApi.deleteRole(2)).rejects.toMatchObject({
      status: 409,
      errorCode: 20020,
    });

    // Role #4 未被引用，可安全删除
    await expect(roleApi.deleteRole(4)).resolves.toBeUndefined();

    const created = await roleApi.createRole({
      roleName: '风控专员',
      roleCode: 'risk_officer',
      sortOrder: 9,
    });
    expect(created.roleCode).toBe('risk_officer');
  });

  it('supports tenant CRUD, member governance, and last-owner removal guard', async () => {
    useAuthStore.getState().loginAsDevMock('super_admin');

    const createdTenant = await tenantApi.createTenant({
      tenantId: 'west-hub',
      name: '西部研发中心',
      maxMembers: 80,
    });
    expect(createdTenant.tenantId).toBe('west-hub');

    await tenantApi.suspendTenant('west-hub');
    const tenants = await tenantApi.listTenants({ page: 0, size: 20 });
    expect(tenants.content.find((t) => t.tenantId === 'west-hub')?.status).toBe('SUSPENDED');

    // 禁止移除租户最后一名 Owner (#10001)
    await expect(tenantApi.removeMember(10001)).rejects.toMatchObject({ status: 409 });

    // 添加并移出普通成员
    await tenantApi.addMember({ accountId: 10099, roleIds: [3], owner: false });
    await expect(tenantApi.removeMember(10099)).resolves.toBeUndefined();
  });

  it('queries audit logs, login stats, files inventory, and publishes/revokes announcements', async () => {
    useAuthStore.getState().loginAsDevMock('super_admin');

    const opLogs = await logApi.queryLogs({ page: 0, size: 10, logType: 'EXCEPTION' });
    expect(opLogs.content).toHaveLength(1);

    const loginStats = await logApi.queryLoginLogs({ page: 0, size: 10 });
    expect(loginStats.todayTotal).toBeGreaterThan(0);
    expect(loginStats.page.content.length).toBeGreaterThan(0);

    const filesPage = await fileApi.queryPage({ page: 0, size: 10 });
    expect(filesPage.content.length).toBeGreaterThanOrEqual(2);

    const published = await announcementApi.publish({
      category: 'SYSTEM',
      title: '测试公告',
      content: '用于验证发布与撤回契约',
      targetType: 'ALL',
    });
    await announcementApi.revoke(published.id);
    const list = await announcementApi.listAdmin({ page: 0, size: 10 });
    expect(list.content.find((a) => a.id === published.id)?.revoked).toBe(true);
  });
});
