/**
 * RBAC 权限判定工具（严格对齐 eagle-cloud 后端角色规范）：
 * - Spring Security JWT roles 可能带或不带 `ROLE_` 前缀，统一规范化后比对
 * - `isPlatformAdmin` 严格对齐后端 `@eagleAuthz.isPlatformAdmin()`：
 *   - 多租户关闭时放行 super_admin 与 admin
 *   - 多租户开启时仅放行 super_admin
 */

export function normalizeRole(role: string): string {
  return role
    .trim()
    .replace(/^ROLE_/i, '')
    .toLowerCase();
}

export function hasRole(userRoles: readonly string[], targetRole: string): boolean {
  const normalizedTarget = normalizeRole(targetRole);
  return userRoles.some((r) => normalizeRole(r) === normalizedTarget);
}

export function hasAnyRole(
  userRoles: readonly string[],
  requiredRoles?: readonly string[],
): boolean {
  if (!requiredRoles || requiredRoles.length === 0) {
    return true;
  }
  return requiredRoles.some((role) => hasRole(userRoles, role));
}

export function isSuperAdmin(userRoles: readonly string[]): boolean {
  return hasRole(userRoles, 'super_admin');
}

export function isPlatformAdmin(userRoles: readonly string[], tenantEnabled: boolean): boolean {
  if (tenantEnabled) {
    return isSuperAdmin(userRoles);
  }
  return hasAnyRole(userRoles, ['super_admin', 'admin']);
}

export function hasPermission(
  userPermissions: readonly string[],
  requiredPermissions?: readonly string[],
  userRoles: readonly string[] = [],
): boolean {
  if (isSuperAdmin(userRoles)) {
    return true;
  }
  if (!requiredPermissions || requiredPermissions.length === 0) {
    return true;
  }
  return requiredPermissions.every((perm) => userPermissions.includes(perm));
}
