import {
  ApartmentOutlined,
  AppstoreOutlined,
  AuditOutlined,
  BgColorsOutlined,
  BookOutlined,
  CloudServerOutlined,
  DashboardOutlined,
  FolderOpenOutlined,
  GlobalOutlined,
  IdcardOutlined,
  LogoutOutlined,
  MenuFoldOutlined,
  MenuUnfoldOutlined,
  MoonOutlined,
  NotificationOutlined,
  SafetyCertificateOutlined,
  SettingOutlined,
  SunOutlined,
  TeamOutlined,
  UserOutlined,
} from '@ant-design/icons';
import { EagleCopilotDrawer, useRegisterAiContext, useRegisterAiTool } from '@eagle/ai';
import {
  getRuntimeConfig,
  hasAnyRole,
  isPlatformAdmin,
  type ModuleMenuItem,
  moduleRegistry,
  type ThemePreference,
  useAuthStore,
  useLocaleStore,
  useTabsStore,
  useThemeStore,
  z,
} from '@eagle/core';
import { Alert, Avatar, Button, Dropdown, Layout, Menu, type MenuProps, Space, Tag } from 'antd';
import { type ReactNode, useEffect, useMemo, useState } from 'react';
import { Outlet, useLocation, useNavigate } from 'react-router';
import { MessageDrawer } from './MessageDrawer';
import { TabBar } from './TabBar';
import { TenantSwitcher } from './TenantSwitcher';

const { Header, Sider, Content } = Layout;

function renderMenuIcon(icon?: ModuleMenuItem['icon']): ReactNode {
  switch (icon) {
    case 'dashboard':
      return <DashboardOutlined />;
    case 'dict':
      return <BookOutlined />;
    case 'tenant':
      return <ApartmentOutlined />;
    case 'monitor':
      return <CloudServerOutlined />;
    case 'users':
      return <TeamOutlined />;
    case 'safety':
      return <SafetyCertificateOutlined />;
    case 'audit':
      return <AuditOutlined />;
    case 'file':
      return <FolderOpenOutlined />;
    case 'notification':
      return <NotificationOutlined />;
    case 'profile':
      return <IdcardOutlined />;
    case 'palette':
      return <BgColorsOutlined />;
    case 'settings':
      return <SettingOutlined />;
    default:
      return <AppstoreOutlined />;
  }
}

export function MainLayout() {
  const [collapsed, setCollapsed] = useState(false);
  const navigate = useNavigate();
  const location = useLocation();

  const user = useAuthStore((s) => s.user);
  const mockMode = useAuthStore((s) => s.mockMode);
  const tenantEnabled = useAuthStore((s) => s.tenantEnabled);
  const logout = useAuthStore((s) => s.logout);

  const locale = useLocaleStore((s) => s.locale);
  const setLocale = useLocaleStore((s) => s.setLocale);
  const t = useLocaleStore((s) => s.t);

  const themePref = useThemeStore((s) => s.preference);
  const resolvedTheme = useThemeStore((s) => s.resolved);
  const density = useThemeStore((s) => s.density);
  const setThemePref = useThemeStore((s) => s.setPreference);
  const setDensity = useThemeStore((s) => s.setDensity);

  const openTab = useTabsStore((s) => s.openTab);
  const tabs = useTabsStore((s) => s.tabs);

  const routes = useMemo(() => moduleRegistry.getAllRoutes(), []);
  const failures = useMemo(() => moduleRegistry.getFailures(), []);
  const enableAi = getRuntimeConfig().enableAi;

  const shellAiContext = useMemo(
    () => ({
      id: 'shell:active-route',
      moduleId: 'shell',
      routePath: location.pathname,
      title: `当前路由 ${location.pathname}`,
      summary: {
        tenantId: user?.tenantId ?? 'default',
        locale,
        theme: themePref,
        openTabsCount: tabs.length,
      },
    }),
    [location.pathname, user?.tenantId, locale, themePref, tabs.length],
  );
  useRegisterAiContext(enableAi ? shellAiContext : null);

  const switchThemeTool = useMemo(
    () => ({
      name: 'shell:switch-theme',
      title: '切换界面主题模式',
      description: '将全站主题切换为 system / light / dark（写操作，需人工确认）',
      riskLevel: 'write' as const,
      inputSchema: z.object({
        preference: z.enum(['system', 'light', 'dark']),
      }),
      execute: ({ preference }: { preference: ThemePreference }) => {
        setThemePref(preference);
        return { applied: preference };
      },
    }),
    [setThemePref],
  );
  useRegisterAiTool(enableAi ? switchThemeTool : null);

  const visibleMenuItems = useMemo<MenuProps['items']>(() => {
    const roles = user?.roles ?? [];
    const filterMenus = (items: ModuleMenuItem[]): MenuProps['items'] =>
      items
        .filter((item) => {
          if (item.platformAdminOnly && !isPlatformAdmin(roles, tenantEnabled)) {
            return false;
          }
          return hasAnyRole(roles, item.roles);
        })
        .map((item) => ({
          key: item.path ?? item.key,
          icon: renderMenuIcon(item.icon),
          label: t(item.label, item.label),
          children: item.children ? filterMenus(item.children) : undefined,
        }));

    return filterMenus(moduleRegistry.getAllMenus());
  }, [user?.roles, tenantEnabled, t]);

  useEffect(() => {
    const matched = routes.find((r) => r.path === location.pathname);
    if (matched) {
      openTab({ path: matched.path, title: matched.title, affix: matched.affix });
    }
  }, [location.pathname, routes, openTab]);

  const activeRefreshKey = tabs.find((tab) => tab.path === location.pathname)?.refreshKey ?? 0;

  const themeMenu: MenuProps['items'] = [
    {
      key: 'system',
      label: `${t('app.theme.system')} (${resolvedTheme === 'dark' ? t('app.theme.dark') : t('app.theme.light')})`,
      onClick: () => setThemePref('system'),
    },
    {
      key: 'light',
      label: t('app.theme.light'),
      onClick: () => setThemePref('light'),
    },
    {
      key: 'dark',
      label: t('app.theme.dark'),
      onClick: () => setThemePref('dark'),
    },
    { type: 'divider' },
    {
      key: 'density:comfortable',
      label: t('app.density.comfortable', '舒适密度'),
      onClick: () => setDensity('comfortable'),
    },
    {
      key: 'density:compact',
      label: t('app.density.compact', '紧凑密度'),
      onClick: () => setDensity('compact'),
    },
  ];

  const userMenu: MenuProps['items'] = [
    {
      key: 'roles',
      disabled: true,
      label: `角色: ${(user?.roles ?? []).join(', ') || 'USER'}`,
    },
    {
      key: 'profile',
      icon: <IdcardOutlined />,
      label: t('system.menu.profile', '个人中心'),
      onClick: () => {
        void navigate('/system/profile');
      },
    },
    { type: 'divider' },
    {
      key: 'logout',
      icon: <LogoutOutlined />,
      danger: true,
      label: t('app.logout'),
      onClick: async () => {
        await logout(false);
        void navigate('/login', { replace: true });
      },
    },
  ];

  const themeIcon = (pref: ThemePreference) =>
    pref === 'dark' || (pref === 'system' && resolvedTheme === 'dark') ? (
      <MoonOutlined />
    ) : (
      <SunOutlined />
    );

  return (
    <Layout className="min-h-screen">
      <Sider
        collapsible
        collapsed={collapsed}
        onCollapse={setCollapsed}
        trigger={null}
        width={232}
        className="border-r border-eagle-border !bg-eagle-panel"
      >
        <div className="flex h-14 items-center gap-2.5 border-b border-eagle-border px-4">
          <div className="flex h-8 w-8 shrink-0 items-center justify-center rounded-lg bg-eagle-brand font-bold text-white">
            E
          </div>
          {!collapsed ? (
            <span className="truncate text-sm font-semibold tracking-tight">{t('app.title')}</span>
          ) : null}
        </div>
        <Menu
          mode="inline"
          selectedKeys={[location.pathname]}
          items={visibleMenuItems}
          onClick={({ key }) => {
            if (key.startsWith('/')) {
              void navigate(key);
            }
          }}
          className="border-r-0 !bg-transparent pt-2"
        />
      </Sider>

      <Layout className="bg-eagle-surface">
        <Header className="flex !h-14 items-center justify-between border-b border-eagle-border !bg-eagle-panel !px-4">
          <Space size={12}>
            <Button
              type="text"
              aria-label="切换侧边栏"
              icon={collapsed ? <MenuUnfoldOutlined /> : <MenuFoldOutlined />}
              onClick={() => setCollapsed((c) => !c)}
            />
            <Tag color={mockMode ? 'orange' : 'green'}>
              {mockMode ? t('app.mockBadge') : t('app.liveBadge')}
            </Tag>
            <TenantSwitcher />
          </Space>

          <Space size={8}>
            {enableAi ? <EagleCopilotDrawer /> : null}
            <MessageDrawer />
            <Button
              type="text"
              size="small"
              icon={<GlobalOutlined />}
              onClick={() => setLocale(locale === 'zh-CN' ? 'en-US' : 'zh-CN')}
            >
              {locale === 'zh-CN' ? 'EN' : '中文'}
            </Button>
            <Dropdown menu={{ items: themeMenu, selectedKeys: [themePref, `density:${density}`] }}>
              <Button type="text" aria-label="切换主题" icon={themeIcon(themePref)} />
            </Dropdown>
            <Dropdown menu={{ items: userMenu }}>
              <button
                type="button"
                className="flex cursor-pointer items-center gap-2 rounded-lg border-0 bg-transparent px-2 py-1 hover:bg-black/5 dark:hover:bg-white/5"
              >
                <Avatar size="small" icon={<UserOutlined />} className="!bg-eagle-brand" />
                <span className="text-sm font-medium">{user?.displayName ?? 'Guest'}</span>
              </button>
            </Dropdown>
          </Space>
        </Header>

        <TabBar />

        <Content className="flex-1 overflow-auto">
          {failures.length > 0 ? (
            <div className="px-5 pt-4">
              <Alert
                type="warning"
                showIcon
                title="部分 MF 2.0 远程微模块加载降级（主基座与其他模块正常运行）"
                description={failures
                  .map((f) => `${f.displayName} (${f.entry}): ${f.reason}`)
                  .join('；')}
              />
            </div>
          ) : null}
          <div key={`${location.pathname}-${activeRefreshKey}`}>
            <Outlet />
          </div>
        </Content>
      </Layout>
    </Layout>
  );
}
