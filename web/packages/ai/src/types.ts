export interface ZodSchemaLike<T = unknown> {
  safeParse: (
    data: unknown,
  ) =>
    | { success: true; data: T }
    | { success: false; error: { issues: Array<{ message: string }> } };
}

/**
 * 业务页面向全局 Copilot 注入的只读脱敏上下文快照。
 * 严禁包含密码、完整手机号、Token 或大段敏感明细。
 */
export interface AiPageContextSnapshot {
  /** 唯一标识，建议格式 `${moduleId}:${pageKey}` */
  id: string;
  moduleId: string;
  routePath: string;
  title: string;
  summary: Record<string, unknown>;
  updatedAt?: string;
}

export type AiToolRiskLevel = 'read' | 'write';

/**
 * 业务模块向全局 Copilot 注册的受控前端动作工具：
 * - `read` 类：校验 RBAC 与 Zod 入参后可直接执行
 * - `write` 类：必须经过人工确认卡片（Human-in-the-loop）确认后才执行
 */
export interface AiToolDefinition<TInput = unknown> {
  name: string;
  title: string;
  description: string;
  riskLevel: AiToolRiskLevel;
  roles?: string[];
  permissions?: string[];
  inputSchema: ZodSchemaLike<TInput>;
  execute: (input: TInput) => Promise<unknown> | unknown;
}

export interface AiToolDescriptor {
  name: string;
  title: string;
  description: string;
  riskLevel: AiToolRiskLevel;
}

export interface PendingToolApproval {
  id: string;
  toolName: string;
  toolTitle: string;
  description: string;
  input: unknown;
  riskLevel: 'write';
  tenantId: string | null;
  createdAt: string;
}

export type ToolInvocationOutcome =
  | { status: 'executed'; result: unknown }
  | { status: 'pending_approval'; approval: PendingToolApproval };
