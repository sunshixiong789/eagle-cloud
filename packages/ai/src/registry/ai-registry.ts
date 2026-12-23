import { eagleEventBus, hasAnyRole, hasPermission, useAuthStore } from '@eagle/core';
import { useEffect } from 'react';
import { create } from 'zustand';
import type {
  AiPageContextSnapshot,
  AiToolDefinition,
  AiToolDescriptor,
  PendingToolApproval,
  ToolInvocationOutcome,
} from '../types';

export interface AiRegistryState {
  contexts: Record<string, AiPageContextSnapshot>;
  tools: Record<string, AiToolDefinition<unknown>>;
  pendingApprovals: PendingToolApproval[];

  registerContext: (snapshot: AiPageContextSnapshot) => void;
  unregisterContext: (id: string) => void;
  getActiveContexts: () => AiPageContextSnapshot[];

  registerTool: <TInput>(tool: AiToolDefinition<TInput>) => void;
  unregisterTool: (name: string) => void;
  listAuthorizedTools: () => AiToolDescriptor[];

  invokeTool: (toolName: string, rawInput: unknown) => Promise<ToolInvocationOutcome>;
  approvePendingTool: (approvalId: string) => Promise<unknown>;
  rejectPendingTool: (approvalId: string) => void;
  clearPendingApprovals: () => void;
}

function assertToolAuthorized(tool: AiToolDefinition<unknown>): void {
  const user = useAuthStore.getState().user;
  const roles = user?.roles ?? [];
  const permissions = user?.permissions ?? [];

  if (tool.roles && tool.roles.length > 0 && !hasAnyRole(roles, tool.roles)) {
    throw new Error(`无权执行工具「${tool.title}」：缺少所需角色 (${tool.roles.join(', ')})`);
  }

  if (
    tool.permissions &&
    tool.permissions.length > 0 &&
    !hasPermission(permissions, tool.permissions, roles)
  ) {
    throw new Error(`无权执行工具「${tool.title}」：缺少所需权限 (${tool.permissions.join(', ')})`);
  }
}

export const useAiRegistryStore = create<AiRegistryState>((set, get) => ({
  contexts: {},
  tools: {},
  pendingApprovals: [],

  registerContext(snapshot) {
    set((state) => ({
      contexts: {
        ...state.contexts,
        [snapshot.id]: {
          ...snapshot,
          updatedAt: snapshot.updatedAt ?? new Date().toISOString(),
        },
      },
    }));
  },

  unregisterContext(id) {
    set((state) => {
      const next = { ...state.contexts };
      delete next[id];
      return { contexts: next };
    });
  },

  getActiveContexts() {
    return Object.values(get().contexts);
  },

  registerTool(tool) {
    set((state) => ({
      tools: {
        ...state.tools,
        [tool.name]: tool as AiToolDefinition<unknown>,
      },
    }));
  },

  unregisterTool(name) {
    set((state) => {
      const next = { ...state.tools };
      delete next[name];
      return { tools: next };
    });
  },

  listAuthorizedTools() {
    const user = useAuthStore.getState().user;
    const roles = user?.roles ?? [];
    const permissions = user?.permissions ?? [];

    return Object.values(get().tools)
      .filter((tool) => {
        if (tool.roles && tool.roles.length > 0 && !hasAnyRole(roles, tool.roles)) {
          return false;
        }
        if (
          tool.permissions &&
          tool.permissions.length > 0 &&
          !hasPermission(permissions, tool.permissions, roles)
        ) {
          return false;
        }
        return true;
      })
      .map((tool) => ({
        name: tool.name,
        title: tool.title,
        description: tool.description,
        riskLevel: tool.riskLevel,
      }));
  },

  async invokeTool(toolName, rawInput) {
    const tool = get().tools[toolName];
    if (!tool) {
      throw new Error(`未找到已注册的前端 AI 工具：${toolName}`);
    }

    // 1. RBAC 权限校验
    assertToolAuthorized(tool);

    // 2. Zod v4 参数校验
    const parsed = tool.inputSchema.safeParse(rawInput);
    if (!parsed.success) {
      const reason = parsed.error.issues[0]?.message ?? '工具入参校验失败';
      throw new Error(`工具「${tool.title}」入参不合法：${reason}`);
    }

    // 3. 写操作强制 Human-in-the-loop 人工确认，绝不自动静默执行
    if (tool.riskLevel === 'write') {
      const approval: PendingToolApproval = {
        id: `approval-${Date.now()}-${Math.random().toString(16).slice(2, 8)}`,
        toolName: tool.name,
        toolTitle: tool.title,
        description: tool.description,
        input: parsed.data,
        riskLevel: 'write',
        tenantId: useAuthStore.getState().user?.tenantId ?? null,
        createdAt: new Date().toISOString(),
      };
      set((state) => ({
        pendingApprovals: [...state.pendingApprovals, approval],
      }));
      return { status: 'pending_approval', approval };
    }

    const result = await tool.execute(parsed.data);
    return { status: 'executed', result };
  },

  async approvePendingTool(approvalId) {
    const approval = get().pendingApprovals.find((item) => item.id === approvalId);
    if (!approval) {
      throw new Error('待确认操作不存在或已过期');
    }

    // 防止切租户后跨租户执行历史审批单
    const currentTenant = useAuthStore.getState().user?.tenantId ?? null;
    if (approval.tenantId !== currentTenant) {
      get().rejectPendingTool(approvalId);
      throw new Error('租户上下文已变更，原操作确认已自动作废');
    }

    const tool = get().tools[approval.toolName];
    if (!tool) {
      get().rejectPendingTool(approvalId);
      throw new Error(`工具「${approval.toolTitle}」已卸载，无法执行`);
    }

    assertToolAuthorized(tool);
    set((state) => ({
      pendingApprovals: state.pendingApprovals.filter((item) => item.id !== approvalId),
    }));
    return tool.execute(approval.input);
  },

  rejectPendingTool(approvalId) {
    set((state) => ({
      pendingApprovals: state.pendingApprovals.filter((item) => item.id !== approvalId),
    }));
  },

  clearPendingApprovals() {
    set({ pendingApprovals: [] });
  },
}));

// 监听跨模块租户切换与登出事件，自动清空未决写操作审批队列，严防跨租户误触发
eagleEventBus.on('tenant:switched', () => {
  useAiRegistryStore.getState().clearPendingApprovals();
});

eagleEventBus.on('auth:logged-out', () => {
  useAiRegistryStore.getState().clearPendingApprovals();
});

/**
 * 页面级 React Hook：挂载时注册只读页面上下文，卸载或依赖变更时自动同步/清理。
 */
export function useRegisterAiContext(snapshot: AiPageContextSnapshot | null): void {
  const registerContext = useAiRegistryStore((s) => s.registerContext);
  const unregisterContext = useAiRegistryStore((s) => s.unregisterContext);

  useEffect(() => {
    if (!snapshot) {
      return;
    }
    registerContext(snapshot);
    return () => {
      unregisterContext(snapshot.id);
    };
  }, [snapshot, registerContext, unregisterContext]);
}

/**
 * 页面级 React Hook：注册受控前端 AI 工具，组件卸载时自动注销。
 */
export function useRegisterAiTool<TInput>(tool: AiToolDefinition<TInput> | null): void {
  const registerTool = useAiRegistryStore((s) => s.registerTool);
  const unregisterTool = useAiRegistryStore((s) => s.unregisterTool);

  useEffect(() => {
    if (!tool) {
      return;
    }
    registerTool(tool);
    return () => {
      unregisterTool(tool.name);
    };
  }, [tool, registerTool, unregisterTool]);
}
