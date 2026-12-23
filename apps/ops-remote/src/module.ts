import type { AppModule } from '@eagle/core';
import { opsLocales } from './locales';
import { OnlineUsersPage } from './pages/OnlineUsersPage';
import { ServiceMonitorPage } from './pages/ServiceMonitorPage';

/**
 * 标准 AppModule 导出：
 * - 独立部署于 `apps/ops-remote`，通过 MF 2.0 `exposes: { './module': './src/module.ts' }` 动态暴露给基座
 * - 独立开发预览时共用 `@eagle/mocks/browser`，与主基座保持完全物理隔离
 */
export const opsRemoteModule: AppModule = {
  id: 'ops-remote',
  name: '运维观测中心',
  source: 'remote',
  version: '0.1.0',
  locales: opsLocales,
  permissions: ['ops:monitor:view', 'ops:session:kick'],
  menus: [
    {
      key: 'ops:services',
      label: 'ops.menu.services',
      path: '/ops/services',
      icon: 'monitor',
      platformAdminOnly: true,
      order: 40,
    },
    {
      key: 'ops:online-users',
      label: 'ops.menu.online',
      path: '/ops/online-users',
      icon: 'users',
      roles: ['admin', 'super_admin'],
      order: 50,
    },
  ],
  routes: [
    {
      path: '/ops/services',
      title: 'ops.menu.services',
      element: ServiceMonitorPage,
      platformAdminOnly: true,
    },
    {
      path: '/ops/online-users',
      title: 'ops.menu.online',
      element: OnlineUsersPage,
      roles: ['admin', 'super_admin'],
    },
  ],
};

export const appModule = opsRemoteModule;
export default opsRemoteModule;
