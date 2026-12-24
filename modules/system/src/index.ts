import type { AppModule } from '@eagle/core';
import { lazy } from 'react';
import { systemLocales } from './locales';

const DashboardPage = lazy(() =>
  import('./features/dashboard/DashboardPage').then((m) => ({ default: m.DashboardPage })),
);
const DictManagementPage = lazy(() =>
  import('./features/dicts/DictManagementPage').then((m) => ({ default: m.DictManagementPage })),
);
const TenantOverviewPage = lazy(() =>
  import('./features/tenants/TenantOverviewPage').then((m) => ({ default: m.TenantOverviewPage })),
);

const UsersPage = lazy(() =>
  import('./features/users/UsersPage').then((m) => ({ default: m.UsersPage })),
);
const RolesPage = lazy(() =>
  import('./features/roles/RolesPage').then((m) => ({ default: m.RolesPage })),
);
const AuditLogsPage = lazy(() =>
  import('./features/audit-logs/AuditLogsPage').then((m) => ({ default: m.AuditLogsPage })),
);
const FilesPage = lazy(() =>
  import('./features/files/FilesPage').then((m) => ({ default: m.FilesPage })),
);
const AnnouncementsPage = lazy(() =>
  import('./features/announcements/AnnouncementsPage').then((m) => ({
    default: m.AnnouncementsPage,
  })),
);
const ProfilePage = lazy(() =>
  import('./features/profile/ProfilePage').then((m) => ({ default: m.ProfilePage })),
);

export const systemModule: AppModule = {
  id: 'system',
  name: '系统工作台',
  source: 'local',
  version: '0.2.0',
  locales: systemLocales,
  permissions: [
    'system:dashboard:view',
    'system:user:manage',
    'system:role:manage',
    'system:tenant:manage',
    'system:dict:view',
    'system:dict:write',
    'system:log:view',
    'system:file:manage',
    'system:announcement:manage',
  ],
  menus: [
    {
      key: 'system:dashboard',
      label: 'system.menu.dashboard',
      path: '/system/dashboard',
      icon: 'dashboard',
      order: 10,
    },
    {
      key: 'system:users',
      label: 'system.menu.users',
      path: '/system/users',
      icon: 'users',
      roles: ['admin', 'super_admin'],
      order: 15,
    },
    {
      key: 'system:roles',
      label: 'system.menu.roles',
      path: '/system/roles',
      icon: 'safety',
      roles: ['admin', 'super_admin'],
      order: 18,
    },
    {
      key: 'system:tenants',
      label: 'system.menu.tenants',
      path: '/system/tenants',
      icon: 'tenant',
      order: 22,
    },
    {
      key: 'system:dicts',
      label: 'system.menu.dicts',
      path: '/system/dicts',
      icon: 'dict',
      order: 26,
    },
    {
      key: 'system:logs',
      label: 'system.menu.logs',
      path: '/system/logs',
      icon: 'audit',
      roles: ['admin', 'super_admin'],
      order: 30,
    },
    {
      key: 'system:files',
      label: 'system.menu.files',
      path: '/system/files',
      icon: 'file',
      order: 34,
    },
    {
      key: 'system:announcements',
      label: 'system.menu.announcements',
      path: '/system/announcements',
      icon: 'notification',
      roles: ['admin', 'super_admin'],
      order: 38,
    },
    {
      key: 'system:profile',
      label: 'system.menu.profile',
      path: '/system/profile',
      icon: 'profile',
      order: 90,
    },
  ],
  routes: [
    {
      path: '/system/dashboard',
      title: 'system.menu.dashboard',
      element: DashboardPage,
      affix: true,
    },
    {
      path: '/system/users',
      title: 'system.menu.users',
      element: UsersPage,
      roles: ['admin', 'super_admin'],
    },
    {
      path: '/system/roles',
      title: 'system.menu.roles',
      element: RolesPage,
      roles: ['admin', 'super_admin'],
    },
    {
      path: '/system/tenants',
      title: 'system.menu.tenants',
      element: TenantOverviewPage,
    },
    {
      path: '/system/dicts',
      title: 'system.menu.dicts',
      element: DictManagementPage,
    },
    {
      path: '/system/logs',
      title: 'system.menu.logs',
      element: AuditLogsPage,
      roles: ['admin', 'super_admin'],
    },
    {
      path: '/system/files',
      title: 'system.menu.files',
      element: FilesPage,
    },
    {
      path: '/system/announcements',
      title: 'system.menu.announcements',
      element: AnnouncementsPage,
      roles: ['admin', 'super_admin'],
    },
    {
      path: '/system/profile',
      title: 'system.menu.profile',
      element: ProfilePage,
    },
  ],
};

export default systemModule;
