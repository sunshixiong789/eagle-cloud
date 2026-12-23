import { eagleEventBus, useAuthStore } from '@eagle/core';
import { useEffect } from 'react';

/**
 * 按 (userId, tenantId) 生成强隔离的 AI 会话 ID，确保切租户后历史消息与上下文完全物理隔离。
 */
export function buildTenantScopedSessionId(
  userId?: string | null,
  tenantId?: string | null,
): string {
  const safeUser = userId?.trim() || 'anonymous';
  const safeTenant = tenantId?.trim() || 'default';
  return `eagle-ai:${safeUser}:${safeTenant}`;
}

export function useTenantScopedSessionId(): string {
  const userId = useAuthStore((s) => s.user?.id);
  const tenantId = useAuthStore((s) => s.user?.tenantId);
  return buildTenantScopedSessionId(userId, tenantId);
}

/**
 * 订阅租户切换与登出事件，触发回调以中止正在进行的流式请求或清理临时状态。
 */
export function useAiTenantIsolationGuard(onContextReset: () => void): void {
  useEffect(() => {
    const offSwitch = eagleEventBus.on('tenant:switched', () => {
      onContextReset();
    });
    const offLogout = eagleEventBus.on('auth:logged-out', () => {
      onContextReset();
    });
    return () => {
      offSwitch();
      offLogout();
    };
  }, [onContextReset]);
}
