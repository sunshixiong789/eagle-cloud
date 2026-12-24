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
import { userApi } from '@eagle/api-sdk';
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
import { useQuery } from '@tanstack/react-query';
import { Alert, Avatar, Button, Dropdown, Layout, Menu, type MenuProps, Tag } from 'antd';
import { type ReactNode, useEffect, useMemo, useState, useSyncExternalStore } from 'react';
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

const subscribeModuleRegistry = (listener: () => void) => moduleRegistry.subscribe(listener);
const getModuleRegistryVersion = () => moduleRegistry.getVersion();

export function MainLayout() {
  const [collapsed, setCollapsed] = useState(false);
  const navigate = useNavigate();
  const location = useLocation();

  const user = useAuthStore((s) => s.user);
  const authenticated = useAuthStore((s) => s.authenticated);
  const mockMode = useAuthStore((s) => s.mockMode);
  const tenantEnabled = useAuthStore((s) => s.tenantEnabled);
  const hydrateUserProfile = useAuthStore((s) => s.hydrateUserProfile);
  const logout = useAuthStore((s) => s.logout);

  const meQuery = useQuery({
    queryKey: ['shell', 'users', 'me', user?.tenantId ?? 'default'],
    queryFn: ({ signal }) => userApi.getMe(signal),
    enabled: authenticated && !mockMode,
    staleTime: 5 * 60_000,
    retry: false,
  });

  useEffect(() => {
    const profile = meQuery.data;
    if (!profile) {
      return;
    }
    hydrateUserProfile({
      displayName: profile.name || profile.nickname || profile.username,
      email: profile.email ?? undefined,
      avatar: profile.avatar ?? undefined,
    });
  }, [meQuery.data, hydrateUserProfile]);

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

  const registryVersion = useSyncExternalStore(subscribeModuleRegistry, getModuleRegistryVersion);
  const routes = useMemo(() => {
    void registryVersion;
    return moduleRegistry.getAllRoutes();
  }, [registryVersion]);
  const failures = useMemo(() => {
    void registryVersion;
    return moduleRegistry.getFailures();
  }, [registryVersion]);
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

    void registryVersion;
    return filterMenus(moduleRegistry.getAllMenus());
  }, [user?.roles, tenantEnabled, t, registryVersion]);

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
        const shouldRedirectBackend = !mockMode;
        await logout(shouldRedirectBackend);
        if (!shouldRedirectBackend) {
          void navigate('/login', { replace: true });
        }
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
        breakpoint="lg"
        onBreakpoint={(broken) => setCollapsed(broken)}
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

      <Layout className="min-w-0 bg-eagle-surface">
        <Header className="flex !h-14 items-center justify-between gap-2 overflow-x-clip border-b border-eagle-border !bg-eagle-panel !px-3 sm:!px-4">
          <div className="flex min-w-0 items-center gap-2 sm:gap-3">
            <Button
              type="text"
              aria-label="切换侧边栏"
              icon={collapsed ? <MenuUnfoldOutlined /> : <MenuFoldOutlined />}
              onClick={() => setCollapsed((c) => !c)}
              className="shrink-0"
            />
            <Tag
              color={mockMode ? 'orange' : 'green'}
              className="m-0 hidden shrink-0 whitespace-nowrap sm:inline-flex"
            >
              {mockMode ? t('app.mockBadge') : t('app.liveBadge')}
            </Tag>
            <TenantSwitcher />
          </div>

          <div className="flex shrink-0 items-center gap-1 sm:gap-2">
            {enableAi ? <EagleCopilotDrawer /> : null}
            <MessageDrawer />
            <Button
              type="text"
              size="small"
              icon={<GlobalOutlined />}
              onClick={() => setLocale(locale === 'zh-CN' ? 'en-US' : 'zh-CN')}
              className="shrink-0 whitespace-nowrap"
            >
              {locale === 'zh-CN' ? 'EN' : '中文'}
            </Button>
            <Dropdown menu={{ items: themeMenu, selectedKeys: [themePref, `density:${density}`] }}>
              <Button
                type="text"
                aria-label="切换主题"
                icon={themeIcon(themePref)}
                className="shrink-0"
              />
            </Dropdown>
            <Dropdown menu={{ items: userMenu }}>
              <button
                type="button"
                data-testid="header-user-trigger"
                className="flex max-w-44 min-w-0 shrink-0 cursor-pointer items-center gap-2 whitespace-nowrap rounded-lg border-0 bg-transparent px-2 py-1 hover:bg-black/5 dark:hover:bg-white/5"
              >
                <Avatar size="small" icon={<UserOutlined />} className="shrink-0 !bg-eagle-brand" />
                <span className="hidden truncate text-sm font-medium md:inline">
                  {user?.displayName ?? 'Guest'}
                </span>
              </button>
            </Dropdown>
          </div>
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
