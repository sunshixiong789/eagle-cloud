import { buildTenantScopedSessionId, useAiRegistryStore } from '@eagle/ai';
import { useAuthStore, z } from '@eagle/core';
import { afterEach, describe, expect, it, vi } from 'vitest';

afterEach(() => {
  const store = useAiRegistryStore.getState();
  for (const name of Object.keys(store.tools)) {
    store.unregisterTool(name);
  }
  for (const id of Object.keys(store.contexts)) {
    store.unregisterContext(id);
  }
  store.clearPendingApprovals();
});

describe('P1.5: @eagle/ai RBAC, Human-in-the-loop approvals, and multi-tenant isolation', () => {
  it('auto-executes authorized read tools and rejects unauthorized roles', async () => {
    useAuthStore.getState().loginAsDevMock('operator');
    const execSpy = vi.fn(({ keyword }: { keyword: string }) => ({ matched: keyword }));

    useAiRegistryStore.getState().registerTool({
      name: 'demo:read-dict',
      title: '查询字典',
      description: '只读检索字典项',
      riskLevel: 'read',
      roles: ['operator', 'admin'],
      inputSchema: z.object({ keyword: z.string().min(1) }),
      execute: execSpy,
    });

    useAiRegistryStore.getState().registerTool({
      name: 'demo:admin-only',
      title: '超管诊断',
      description: '仅平台管理员可执行',
      riskLevel: 'read',
      roles: ['super_admin'],
      inputSchema: z.object({}),
      execute: () => ({ ok: true }),
    });

    const outcome = await useAiRegistryStore
      .getState()
      .invokeTool('demo:read-dict', { keyword: 'STATUS' });
    expect(outcome).toEqual({ status: 'executed', result: { matched: 'STATUS' } });
    expect(execSpy).toHaveBeenCalledTimes(1);

    await expect(useAiRegistryStore.getState().invokeTool('demo:admin-only', {})).rejects.toThrow(
      '无权执行工具',
    );
  });

  it('queues write tools for Human-in-the-loop confirmation and validates input with Zod v4', async () => {
    useAuthStore.getState().loginAsDevMock('super_admin');
    const writeExec = vi.fn(({ count }: { count: number }) => ({ updated: count }));

    useAiRegistryStore.getState().registerTool({
      name: 'demo:batch-update',
      title: '批量变更配置',
      description: '修改租户配置项',
      riskLevel: 'write',
      inputSchema: z.object({ count: z.number().int().positive('数量必须大于 0') }),
      execute: writeExec,
    });

    // 非法入参应直接拦截
    await expect(
      useAiRegistryStore.getState().invokeTool('demo:batch-update', { count: -1 }),
    ).rejects.toThrow('数量必须大于 0');

    // 合法写操作不得静默执行，必须进入人工确认队列
    const queued = await useAiRegistryStore
      .getState()
      .invokeTool('demo:batch-update', { count: 3 });
    expect(queued.status).toBe('pending_approval');
    expect(writeExec).not.toHaveBeenCalled();
    expect(useAiRegistryStore.getState().pendingApprovals).toHaveLength(1);

    // 人工点击确认后方可执行
    if (queued.status === 'pending_approval') {
      const result = await useAiRegistryStore.getState().approvePendingTool(queued.approval.id);
      expect(result).toEqual({ updated: 3 });
      expect(writeExec).toHaveBeenCalledWith({ count: 3 });
      expect(useAiRegistryStore.getState().pendingApprovals).toHaveLength(0);
    }
  });

  it('isolates session IDs per tenant and clears pending write approvals on tenant switch', async () => {
    useAuthStore.getState().loginAsDevMock('super_admin');
    expect(buildTenantScopedSessionId('10001', 'eagle-hq')).toBe('eagle-ai:10001:eagle-hq');
    expect(buildTenantScopedSessionId('10001', 'east-china')).toBe('eagle-ai:10001:east-china');

    useAiRegistryStore.getState().registerTool({
      name: 'demo:write-op',
      title: '租户写操作',
      description: '需人工确认',
      riskLevel: 'write',
      inputSchema: z.object({ target: z.string() }),
      execute: () => ({ ok: true }),
    });

    await useAiRegistryStore.getState().invokeTool('demo:write-op', { target: 'a' });
    expect(useAiRegistryStore.getState().pendingApprovals).toHaveLength(1);

    // 切换租户后自动清空旧租户待确认队列
    await useAuthStore.getState().switchTenant('east-china');
    expect(useAiRegistryStore.getState().pendingApprovals).toHaveLength(0);
  });
});
