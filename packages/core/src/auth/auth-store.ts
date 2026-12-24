import { create } from 'zustand';
import { eagleEventBus } from '../events/event-bus';
import { broadcastAuthSync, subscribeAuthSync } from './auth-sync';
import {
  decodeJwtClaims,
  exchangeAuthorizationCode,
  flushPendingTokenRevocation,
  loginBySmsCode,
  performOAuthLogout,
  refreshAccessToken,
  startPkceAuthorizeRedirect,
  switchTenantToken,
} from './oauth-client';
import { tokenStorage } from './token-storage';

export interface EagleUserProfile {
  id: string;
  username: string;
  displayName: string;
  email?: string;
  avatar?: string;
  roles: string[];
  permissions: string[];
  tenantId: string | null;
}

export interface TenantOption {
  tenantId: string;
  name: string;
  owner: boolean;
  lastActiveAt: string | null;
  current: boolean;
}

export interface AuthState {
  initialized: boolean;
  authenticated: boolean;
  /** 是否处于前端 Dev Mock 演示态（未启动 eagle-cloud 后端时完整可玩） */
  mockMode: boolean;
  /** 多租户模式开关（与后端 eagle.tenant.enabled 联动） */
  tenantEnabled: boolean;
  /** 仅 ROLE_super_admin 允许显式指定跨租户调试头 X-Tenant-Id */
  superAdminOverrideTenantId: string | null;
  user: EagleUserProfile | null;
  tenants: TenantOption[];

  hydrate: (defaultMockMode?: boolean) => Promise<void>;
  loginWithPkce: () => Promise<void>;
  handlePkceCallback: (code: string, state: string | null) => Promise<void>;
  loginWithSms: (phone: string, code: string) => Promise<void>;
  loginAsDevMock: (role?: 'super_admin' | 'admin' | 'operator') => void;
  setTenantEnabled: (enabled: boolean) => void;
  hydrateUserProfile: (
    partial: Partial<Pick<EagleUserProfile, 'displayName' | 'email' | 'avatar' | 'permissions'>>,
  ) => void;
  setTenants: (tenants: TenantOption[]) => void;
  switchTenant: (tenantId: string) => Promise<void>;
  setSuperAdminOverrideTenant: (tenantId: string | null) => void;
  logout: (redirectBackend?: boolean) => Promise<void>;
}

const MOCK_TENANTS: TenantOption[] = [
  {
    tenantId: 'eagle-hq',
    name: 'Eagle 集团总部',
    owner: true,
    lastActiveAt: '2026-12-22T18:30:00',
    current: true,
  },
  {
    tenantId: 'east-china',
    name: '华东交付中心',
    owner: false,
    lastActiveAt: '2026-12-21T11:20:00',
    current: false,
  },
  {
    tenantId: 'cloud-lab',
    name: '云原生实验室',
    owner: true,
    lastActiveAt: '2026-12-20T09:15:00',
    current: false,
  },
];

function buildProfileFromToken(accessToken: string): EagleUserProfile {
  const claims = decodeJwtClaims(accessToken);
  const roles = claims.roles ?? claims.authorities ?? [];
  return {
    id: String(claims.user_id ?? claims.account_id ?? claims.sub ?? 'unknown'),
    username: claims.username ?? claims.sub ?? 'user',
    displayName: claims.name ?? claims.username ?? claims.sub ?? 'Eagle User',
    roles,
    permissions: [],
    tenantId: claims.tenant_id ?? null,
  };
}

function buildMockProfile(
  role: 'super_admin' | 'admin' | 'operator',
  tenantId: string,
): EagleUserProfile {
  const roleMap: Record<typeof role, string[]> = {
    super_admin: ['ROLE_super_admin', 'ROLE_admin'],
    admin: ['ROLE_admin'],
    operator: ['ROLE_operator'],
  };
  const nameMap: Record<typeof role, string> = {
    super_admin: '平台超级管理员 (Mock)',
    admin: '租户管理员 (Mock)',
    operator: '业务运营专员 (Mock)',
  };
  return {
    id: '10001',
    username: role,
    displayName: nameMap[role],
    email: `${role}@eagle-cloud.local`,
    roles: roleMap[role],
    permissions:
      role === 'operator'
        ? ['system:dashboard:view', 'system:dict:view']
        : [
            'system:dashboard:view',
            'system:dict:view',
            'system:dict:write',
            'ops:monitor:view',
            'ops:session:kick',
          ],
    tenantId,
  };
}

const PROACTIVE_REFRESH_LEAD_MS = 60_000;
const MAX_TIMER_DELAY_MS = 2_147_483_647;
let proactiveRefreshTimer: ReturnType<typeof setTimeout> | null = null;

export function stopTokenAutoRefresh(): void {
  if (proactiveRefreshTimer !== null) {
    clearTimeout(proactiveRefreshTimer);
    proactiveRefreshTimer = null;
  }
}

function scheduleTokenAutoRefresh(expiresAt: number): void {
  stopTokenAutoRefresh();
  const snap = tokenStorage.get();
  if (!snap?.refreshToken || snap.accessToken.startsWith('mock.')) {
    return;
  }

  const delay = Math.min(
    MAX_TIMER_DELAY_MS,
    Math.max(1_000, expiresAt - Date.now() - PROACTIVE_REFRESH_LEAD_MS),
  );

  proactiveRefreshTimer = setTimeout(() => {
    proactiveRefreshTimer = null;
    const state = useAuthStore.getState();
    if (!state.authenticated || state.mockMode) {
      return;
    }
    void refreshAccessToken().then((refreshed) => {
      if (refreshed && !refreshed.accessToken.startsWith('mock.')) {
        useAuthStore.setState({ user: buildProfileFromToken(refreshed.accessToken) });
        scheduleTokenAutoRefresh(refreshed.expiresAt);
      }
    });
  }, delay);

  // Node / Vitest 环境下不阻塞进程退出
  (proactiveRefreshTimer as unknown as { unref?: () => void })?.unref?.();
}

export const useAuthStore = create<AuthState>((set, get) => ({
  initialized: false,
  authenticated: false,
  mockMode: false,
  tenantEnabled: true,
  superAdminOverrideTenantId: null,
  user: null,
  tenants: [],

  async hydrate(defaultMockMode = false) {
    // 若上一跳经 OIDC /connect/logout 回跳，先完成挂起的 refresh_token 吊销
    await flushPendingTokenRevocation();

    const snap = tokenStorage.get();
    if (snap && !tokenStorage.isExpired()) {
      const isMockToken = snap.accessToken.startsWith('mock.');
      if (isMockToken) {
        if (!defaultMockMode) {
          tokenStorage.clear();
          set({
            initialized: true,
            authenticated: false,
            mockMode: false,
            user: null,
          });
          return;
        }
        const [, rolePart = 'super_admin', tenantPart = 'eagle-hq'] = snap.accessToken.split('.');
        const role = rolePart === 'admin' || rolePart === 'operator' ? rolePart : 'super_admin';
        set({
          initialized: true,
          authenticated: true,
          mockMode: true,
          user: buildMockProfile(role, tenantPart),
          tenants: MOCK_TENANTS.map((t) => ({ ...t, current: t.tenantId === tenantPart })),
        });
        return;
      }

      set({
        initialized: true,
        authenticated: true,
        mockMode: false,
        user: buildProfileFromToken(snap.accessToken),
      });
      scheduleTokenAutoRefresh(snap.expiresAt);
      return;
    }

    // AccessToken 已过期但持有 RefreshToken 时，启动期先尝试无感续期而非直接登出
    if (snap?.refreshToken && !snap.accessToken.startsWith('mock.')) {
      const refreshed = await refreshAccessToken();
      if (refreshed) {
        set({
          initialized: true,
          authenticated: true,
          mockMode: false,
          user: buildProfileFromToken(refreshed.accessToken),
        });
        scheduleTokenAutoRefresh(refreshed.expiresAt);
        return;
      }
    }

    if (snap?.accessToken.startsWith('mock.')) {
      tokenStorage.clear();
    }

    stopTokenAutoRefresh();
    set({
      initialized: true,
      authenticated: false,
      mockMode: defaultMockMode,
      user: null,
    });
  },

  async loginWithPkce() {
    set({ mockMode: false });
    await startPkceAuthorizeRedirect();
  },

  async handlePkceCallback(code: string, state: string | null) {
    const snapshot = await exchangeAuthorizationCode(code, state);
    set({
      initialized: true,
      authenticated: true,
      mockMode: false,
      user: buildProfileFromToken(snapshot.accessToken),
    });
    scheduleTokenAutoRefresh(snapshot.expiresAt);
    broadcastAuthSync('auth:login', { snapshot });
  },

  async loginWithSms(phone: string, code: string) {
    const snapshot = await loginBySmsCode(phone, code);
    set({
      initialized: true,
      authenticated: true,
      mockMode: false,
      user: buildProfileFromToken(snapshot.accessToken),
    });
    scheduleTokenAutoRefresh(snapshot.expiresAt);
    broadcastAuthSync('auth:login', { snapshot });
  },

  loginAsDevMock(role = 'super_admin') {
    const initialTenant = 'eagle-hq';
    tokenStorage.set({
      accessToken: `mock.${role}.${initialTenant}`,
      refreshToken: 'mock.refresh',
      expiresAt: Date.now() + 24 * 3600 * 1000,
    });
    set({
      initialized: true,
      authenticated: true,
      mockMode: true,
      superAdminOverrideTenantId: null,
      user: buildMockProfile(role, initialTenant),
      tenants: MOCK_TENANTS.map((t) => ({ ...t, current: t.tenantId === initialTenant })),
    });
    broadcastAuthSync('auth:login');
  },

  setTenantEnabled(enabled) {
    set({ tenantEnabled: enabled });
  },

  hydrateUserProfile(partial) {
    set((state) => {
      if (!state.user) {
        return state;
      }
      return {
        user: {
          ...state.user,
          displayName: partial.displayName ?? state.user.displayName,
          email: partial.email ?? state.user.email,
          avatar: partial.avatar ?? state.user.avatar,
          permissions: partial.permissions ?? state.user.permissions,
        },
      };
    });
  },

  setTenants(tenants) {
    set({ tenants });
  },

  async switchTenant(tenantId: string) {
    const state = get();
    if (state.mockMode && state.user) {
      const role = state.user.username as 'super_admin' | 'admin' | 'operator';
      const mockSnapshot = {
        accessToken: `mock.${role}.${tenantId}`,
        refreshToken: 'mock.refresh',
        expiresAt: Date.now() + 24 * 3600 * 1000,
      };
      tokenStorage.set(mockSnapshot);
      set({
        user: { ...state.user, tenantId },
        superAdminOverrideTenantId: null,
        tenants: state.tenants.map((t) => ({ ...t, current: t.tenantId === tenantId })),
      });
      eagleEventBus.emit('tenant:switched', { tenantId });
      broadcastAuthSync('auth:tenant-switched', { tenantId, snapshot: mockSnapshot });
      return;
    }

    // 真实模式：严格调用 eagle-auth-service grant_type=tenant_switch 换取新租户 JWT
    const nextSnapshot = await switchTenantToken(tenantId);
    const nextUser = buildProfileFromToken(nextSnapshot.accessToken);
    set({
      user: nextUser,
      superAdminOverrideTenantId: null,
      tenants: state.tenants.map((t) => ({ ...t, current: t.tenantId === tenantId })),
    });
    scheduleTokenAutoRefresh(nextSnapshot.expiresAt);
    eagleEventBus.emit('tenant:switched', { tenantId });
    broadcastAuthSync('auth:tenant-switched', { tenantId, snapshot: nextSnapshot });
  },

  setSuperAdminOverrideTenant(tenantId) {
    set({ superAdminOverrideTenantId: tenantId });
  },

  async logout(redirectBackend = false) {
    stopTokenAutoRefresh();
    const isMock = get().mockMode;
    await performOAuthLogout(!isMock && redirectBackend, !isMock);
    set({
      authenticated: false,
      user: null,
      tenants: [],
      superAdminOverrideTenantId: null,
    });
    eagleEventBus.emit('auth:logged-out', { reason: 'user-logout' });
    broadcastAuthSync('auth:logout');
  },
}));

/**
 * 安装跨标签页认证同步监听：
 * 当用户在任一标签页登出或切换租户时，同步通知其余标签页，防止会话与租户上下文撕裂。
 */
let authSyncUnsubscribe: (() => void) | null = null;

export function installAuthCrossTabSync(): () => void {
  if (authSyncUnsubscribe) {
    return authSyncUnsubscribe;
  }
  const unsubscribe = subscribeAuthSync((msg) => {
    if (msg.type === 'auth:logout') {
      stopTokenAutoRefresh();
      tokenStorage.clear();
      useAuthStore.setState({
        authenticated: false,
        user: null,
        tenants: [],
        superAdminOverrideTenantId: null,
      });
      eagleEventBus.emit('auth:logged-out', { reason: 'cross-tab-logout' });
    } else if (msg.type === 'auth:tenant-switched' && msg.tenantId) {
      const current = useAuthStore.getState();
      if (!current.authenticated) {
        return;
      }

      if (!msg.snapshot?.accessToken) {
        // 严禁在未同步新租户 JWT 的情况下仅修改前端展示租户（防多租户上下文撕裂）
        stopTokenAutoRefresh();
        tokenStorage.clear();
        useAuthStore.setState({
          authenticated: false,
          user: null,
          tenants: [],
          superAdminOverrideTenantId: null,
        });
        eagleEventBus.emit('auth:logged-out', { reason: 'cross-tab-tenant-desync' });
        return;
      }

      const isMockSnapshot = msg.snapshot.accessToken.startsWith('mock.');
      if (isMockSnapshot && !current.mockMode) {
        return;
      }

      tokenStorage.set(msg.snapshot);
      const nextUser = isMockSnapshot
        ? current.user
          ? { ...current.user, tenantId: msg.tenantId }
          : buildMockProfile('super_admin', msg.tenantId)
        : buildProfileFromToken(msg.snapshot.accessToken);
      const resolvedTenantId = nextUser.tenantId ?? msg.tenantId;

      useAuthStore.setState({
        user: nextUser,
        superAdminOverrideTenantId: null,
        tenants: current.tenants.map((t) => ({ ...t, current: t.tenantId === resolvedTenantId })),
      });
      if (!isMockSnapshot) {
        scheduleTokenAutoRefresh(msg.snapshot.expiresAt);
      }
      eagleEventBus.emit('tenant:switched', { tenantId: resolvedTenantId });
    } else if (msg.type === 'auth:token-refreshed' && msg.snapshot?.accessToken) {
      const current = useAuthStore.getState();
      if (!current.authenticated) {
        return;
      }
      const isMockSnapshot = msg.snapshot.accessToken.startsWith('mock.');
      if (isMockSnapshot && !current.mockMode) {
        return;
      }
      tokenStorage.set(msg.snapshot);
      if (!isMockSnapshot) {
        useAuthStore.setState({ user: buildProfileFromToken(msg.snapshot.accessToken) });
        scheduleTokenAutoRefresh(msg.snapshot.expiresAt);
      }
    }
  });

  authSyncUnsubscribe = () => {
    unsubscribe();
    authSyncUnsubscribe = null;
  };
  return authSyncUnsubscribe;
}
