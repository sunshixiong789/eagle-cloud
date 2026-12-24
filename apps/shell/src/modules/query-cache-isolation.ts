import { eagleEventBus, useTabsStore } from '@eagle/core';
import type { QueryClient } from '@tanstack/react-query';

/**
 * 订阅多租户切换与登出事件，统一隔离 TanStack Query 缓存：
 * - 登出（含跨标签页登出）：中止在途请求、彻底清空所有 Query 缓存并重置标签页，防止下一账号看到遗留数据
 * - 切换租户（含跨标签页切换）：中止在途旧租户请求、移除非活跃旧租户缓存、重置并重新拉取当前活跃视图，防止闪现旧租户数据
 */
export function installQueryCacheIsolation(queryClient: QueryClient): () => void {
  const offLogout = eagleEventBus.on('auth:logged-out', () => {
    void queryClient.cancelQueries();
    queryClient.clear();
    useTabsStore.getState().reset();
  });

  const offTenantSwitch = eagleEventBus.on('tenant:switched', () => {
    void queryClient.cancelQueries();
    queryClient.removeQueries({ type: 'inactive' });
    void queryClient.resetQueries({ type: 'active' });
  });

  return () => {
    offLogout();
    offTenantSwitch();
  };
}
