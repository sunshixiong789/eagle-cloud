import { hasAnyRole, hasPermission, isPlatformAdmin, useAuthStore } from '@eagle/core';
import type { ReactNode } from 'react';

export interface AuthGuardProps {
  roles?: string[];
  permissions?: string[];
  platformAdminOnly?: boolean;
  fallback?: ReactNode;
  children: ReactNode;
}

/**
 * 按钮 / 区块级权限控制组件（对齐 eagle-cloud 角色与 @eagleAuthz.isPlatformAdmin()）
 */
export function AuthGuard({
  roles,
  permissions,
  platformAdminOnly = false,
  fallback = null,
  children,
}: AuthGuardProps) {
  const user = useAuthStore((s) => s.user);
  const tenantEnabled = useAuthStore((s) => s.tenantEnabled);

  if (!user) {
    return <>{fallback}</>;
  }

  if (platformAdminOnly && !isPlatformAdmin(user.roles, tenantEnabled)) {
    return <>{fallback}</>;
  }

  if (!hasAnyRole(user.roles, roles)) {
    return <>{fallback}</>;
  }

  if (!hasPermission(user.permissions, permissions, user.roles)) {
    return <>{fallback}</>;
  }

  return <>{children}</>;
}
