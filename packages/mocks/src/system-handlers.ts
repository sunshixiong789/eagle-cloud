import {
  type AnnouncementAdminView,
  type CreateRoleRequest,
  EAGLE_ERROR_CODE,
  type FileMetadataResponse,
  type LoginLogItemResponse,
  type LogResponse,
  type RoleResponse,
  type TenantMemberResponse,
  type TenantResponse,
  type UserResponse,
} from '@eagle/api-sdk';
import { HttpResponse, http } from 'msw';
import { buildMockSpringPage } from './data';

const INITIAL_ROLES: RoleResponse[] = [
  {
    id: 1,
    roleName: '平台超级管理员',
    roleCode: 'super_admin',
    roleDesc: '全局跨租户治理与系统运维最高权限',
    roleType: 'SYSTEM',
    dataScope: 'ALL',
    sortOrder: 1,
    status: 'ENABLE',
    createTime: '2026-10-01T08:00:00',
  },
  {
    id: 2,
    roleName: '租户管理员',
    roleCode: 'admin',
    roleDesc: '当前租户内用户、角色、成员与公告管理权限',
    roleType: 'SYSTEM',
    dataScope: 'ALL',
    sortOrder: 2,
    status: 'ENABLE',
    createTime: '2026-10-01T08:05:00',
  },
  {
    id: 3,
    roleName: '业务运营专员',
    roleCode: 'operator',
    roleDesc: '查看仪表盘、数据字典及日常业务数据',
    roleType: 'CUSTOM',
    dataScope: 'DEPT_AND_CHILD',
    sortOrder: 3,
    status: 'ENABLE',
    createTime: '2026-11-10T10:30:00',
  },
  {
    id: 4,
    roleName: '审计只读角色',
    roleCode: 'auditor',
    roleDesc: '仅允许查看合规审计日志（未分配给成员，可安全删除演示）',
    roleType: 'CUSTOM',
    dataScope: 'SELF',
    sortOrder: 4,
    status: 'DISABLE',
    createTime: '2026-12-01T14:20:00',
  },
];

const INITIAL_USERS: UserResponse[] = [
  {
    id: 10001,
    accountId: 10001,
    username: 'super_admin',
    phone: '13800138000',
    email: 'super_admin@eagle-cloud.local',
    name: '陈鹰',
    nickname: '平台超管',
    avatar: null,
    createdAt: '2026-10-01T08:00:00',
    lastLoginAt: '2026-12-22T20:15:30',
    online: true,
    loginStatus: 'ONLINE',
    blacklisted: false,
    blacklistId: null,
    roles: [
      { id: 1, roleName: '平台超级管理员', roleCode: 'super_admin', status: 'ENABLE' },
      { id: 2, roleName: '租户管理员', roleCode: 'admin', status: 'ENABLE' },
    ],
  },
  {
    id: 10028,
    accountId: 10028,
    username: 'ops_zhang',
    phone: '13912345678',
    email: 'zhang@eagle-cloud.local',
    name: '张运维',
    nickname: '小张',
    avatar: null,
    createdAt: '2026-11-02T11:20:00',
    lastLoginAt: '2026-12-22T19:40:12',
    online: true,
    loginStatus: 'ONLINE',
    blacklisted: false,
    blacklistId: null,
    roles: [{ id: 2, roleName: '租户管理员', roleCode: 'admin', status: 'ENABLE' }],
  },
  {
    id: 10042,
    accountId: 10042,
    username: 'finance_li',
    phone: '13788889999',
    email: 'li@eagle-cloud.local',
    name: '李财务',
    nickname: '小李',
    avatar: null,
    createdAt: '2026-11-18T15:10:00',
    lastLoginAt: '2026-12-21T17:02:45',
    online: false,
    loginStatus: 'OFFLINE',
    blacklisted: false,
    blacklistId: null,
    roles: [{ id: 3, roleName: '业务运营专员', roleCode: 'operator', status: 'ENABLE' }],
  },
];

const INITIAL_TENANTS: TenantResponse[] = [
  {
    id: 1,
    tenantId: 'eagle-hq',
    name: 'Eagle 集团总部',
    status: 'ACTIVE',
    domain: 'hq.eagle-cloud.local',
    contactName: '陈鹰',
    contactPhone: '13800138000',
    expireTime: '2028-12-31T23:59:59',
    maxMembers: 500,
    createTime: '2026-10-01T08:00:00',
  },
  {
    id: 2,
    tenantId: 'east-china',
    name: '华东交付中心',
    status: 'ACTIVE',
    domain: 'east.eagle-cloud.local',
    contactName: '张运维',
    contactPhone: '13912345678',
    expireTime: '2027-06-30T23:59:59',
    maxMembers: 100,
    createTime: '2026-11-05T10:00:00',
  },
  {
    id: 3,
    tenantId: 'cloud-lab',
    name: '云原生实验室',
    status: 'SUSPENDED',
    domain: 'lab.eagle-cloud.local',
    contactName: '李财务',
    contactPhone: '13788889999',
    expireTime: '2027-03-31T23:59:59',
    maxMembers: 50,
    createTime: '2026-12-01T09:30:00',
  },
];

const INITIAL_MEMBERS: TenantMemberResponse[] = [
  {
    id: 501,
    tenantId: 'eagle-hq',
    accountId: 10001,
    status: 'ACTIVE',
    owner: true,
    joinedAt: '2026-10-01T08:00:00',
    lastActiveAt: '2026-12-22T20:15:30',
    roleIds: [1, 2],
  },
  {
    id: 502,
    tenantId: 'eagle-hq',
    accountId: 10028,
    status: 'ACTIVE',
    owner: false,
    joinedAt: '2026-11-02T11:25:00',
    lastActiveAt: '2026-12-22T19:40:12',
    roleIds: [2],
  },
  {
    id: 503,
    tenantId: 'eagle-hq',
    accountId: 10042,
    status: 'ACTIVE',
    owner: false,
    joinedAt: '2026-11-18T15:15:00',
    lastActiveAt: '2026-12-21T17:02:45',
    roleIds: [3],
  },
];

const INITIAL_LOGS: LogResponse[] = [
  {
    id: 80001,
    logType: 'OPERATION',
    title: '分配用户角色',
    userId: 10001,
    username: 'super_admin',
    remoteAddr: '192.168.10.24',
    userAgent: 'Mozilla/5.0 Chrome/150.0',
    requestUri: '/system/users/10028/roles',
    method: 'PATCH',
    params: '{"roleIds":[2]}',
    result: '204 No Content',
    time: 42,
    exception: null,
    serviceId: 'eagle-system-service',
    status: 'SUCCESS',
    createTime: '2026-12-22T20:10:11',
  },
  {
    id: 80002,
    logType: 'AUDIT',
    title: '切换多租户令牌',
    userId: 10001,
    username: 'super_admin',
    remoteAddr: '192.168.10.24',
    userAgent: 'Mozilla/5.0 Chrome/150.0',
    requestUri: '/oauth2/token',
    method: 'POST',
    params: '{"grant_type":"tenant_switch","tenant_id":"east-china"}',
    result: '200 OK',
    time: 65,
    exception: null,
    serviceId: 'eagle-auth-service',
    status: 'SUCCESS',
    createTime: '2026-12-22T19:52:04',
  },
  {
    id: 80003,
    logType: 'EXCEPTION',
    title: '删除被引用角色被拒绝',
    userId: 10028,
    username: 'ops_zhang',
    remoteAddr: '192.168.10.89',
    userAgent: 'Mozilla/5.0 Edge/150.0',
    requestUri: '/system/roles/2',
    method: 'DELETE',
    params: '{}',
    result: null,
    time: 18,
    exception:
      'AppException(409, errorCode=20020): Role is still referenced by active tenant members',
    serviceId: 'eagle-system-service',
    status: 'FAILURE',
    createTime: '2026-12-22T18:45:33',
  },
];

const INITIAL_LOGIN_LOGS: LoginLogItemResponse[] = [
  {
    id: 90001,
    userId: 10001,
    username: 'super_admin',
    ip: '192.168.10.24',
    browser: 'Chrome 150',
    os: 'macOS',
    status: 'SUCCESS',
    loginTime: '2026-12-22T20:15:30',
    failReason: null,
  },
  {
    id: 90002,
    userId: 10028,
    username: 'ops_zhang',
    ip: '192.168.10.89',
    browser: 'Edge 150',
    os: 'Windows 11',
    status: 'SUCCESS',
    loginTime: '2026-12-22T14:05:11',
    failReason: null,
  },
  {
    id: 90003,
    userId: null,
    username: 'unknown_bot',
    ip: '203.0.113.45',
    browser: 'Curl',
    os: 'Linux',
    status: 'FAIL',
    loginTime: '2026-12-22T11:19:08',
    failReason: '短信验证码错误或已过期',
  },
];

const INITIAL_FILES: FileMetadataResponse[] = [
  {
    id: 10081,
    originalName: 'eagle-cloud-architecture-v2.pdf',
    size: 1_842_900,
    contentType: 'application/pdf',
    uploadedBy: '10001',
    url: '/api/files/10081',
    uploadedAt: '2026-12-22T16:20:00',
  },
  {
    id: 10082,
    originalName: 'tenant-onboarding-checklist.xlsx',
    size: 245_760,
    contentType: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
    uploadedBy: '10028',
    url: '/api/files/10082',
    uploadedAt: '2026-12-21T10:12:00',
  },
];

const INITIAL_ANNOUNCEMENTS: AnnouncementAdminView[] = [
  {
    id: 3001,
    category: 'SYSTEM',
    title: 'Eagle Cloud Web 二期企业级系统管理域正式上线',
    content: '已完整对齐用户角色、租户治理、审计日志、文件存储与公告广播 9 大后端模块。',
    targetType: 'ALL',
    targetFilter: { roles: [], tags: [] },
    publishTime: '2026-12-22T19:00:00',
    expireTime: '2027-01-31T23:59:59',
    revoked: false,
    createTime: '2026-12-22T18:55:00',
  },
  {
    id: 3002,
    category: 'MAINTENANCE',
    title: '周末例行数据库只读演练窗口通知',
    content: '周日凌晨 02:00 - 02:30 将执行备份恢复演练，期间文件上传将自动进入 202 暂存队列。',
    targetType: 'ROLE',
    targetFilter: { roles: ['admin', 'super_admin'], tags: [] },
    publishTime: '2026-12-20T12:00:00',
    expireTime: null,
    revoked: false,
    createTime: '2026-12-20T11:30:00',
  },
];

let rolesState: RoleResponse[] = structuredClone(INITIAL_ROLES);
let usersState: UserResponse[] = structuredClone(INITIAL_USERS);
let tenantsState: TenantResponse[] = structuredClone(INITIAL_TENANTS);
let membersState: TenantMemberResponse[] = structuredClone(INITIAL_MEMBERS);
let filesState: FileMetadataResponse[] = structuredClone(INITIAL_FILES);
let announcementsState: AnnouncementAdminView[] = structuredClone(INITIAL_ANNOUNCEMENTS);
let seq = 20000;

export function resetSystemMockState(): void {
  rolesState = structuredClone(INITIAL_ROLES);
  usersState = structuredClone(INITIAL_USERS);
  tenantsState = structuredClone(INITIAL_TENANTS);
  membersState = structuredClone(INITIAL_MEMBERS);
  filesState = structuredClone(INITIAL_FILES);
  announcementsState = structuredClone(INITIAL_ANNOUNCEMENTS);
  seq = 20000;
}

export const systemDomainMockHandlers = [
  // ======================== 用户管理 (/system/users) ========================
  http.get('*/system/users/me', () => {
    return HttpResponse.json(usersState[0]);
  }),

  http.put('*/system/users/me', async ({ request }) => {
    const body = (await request.json()) as Partial<UserResponse>;
    const current = usersState[0];
    if (!current) {
      return HttpResponse.json({ status: 404, message: 'User not found' }, { status: 404 });
    }
    const updated: UserResponse = {
      ...current,
      name: body.name ?? current.name,
      nickname: body.nickname ?? current.nickname,
      email: body.email ?? current.email,
      avatar: body.avatar ?? current.avatar,
    };
    usersState[0] = updated;
    return HttpResponse.json(updated);
  }),

  http.get('*/system/users/query', ({ request }) => {
    const url = new URL(request.url);
    const page = Number(url.searchParams.get('page') ?? 0);
    const size = Number(url.searchParams.get('size') ?? 10);
    const username = url.searchParams.get('username')?.trim().toLowerCase();
    const filtered = username
      ? usersState.filter(
          (u) =>
            u.username.toLowerCase().includes(username) ||
            (u.name ?? '').toLowerCase().includes(username),
        )
      : usersState;
    return HttpResponse.json(buildMockSpringPage(filtered, page, size));
  }),

  http.put('*/system/users/:id', async ({ params, request }) => {
    const id = Number(params.id);
    const body = (await request.json()) as Partial<UserResponse>;
    usersState = usersState.map((u) => (u.id === id ? { ...u, ...body } : u));
    const found = usersState.find((u) => u.id === id);
    return found
      ? HttpResponse.json<UserResponse>(found)
      : HttpResponse.json(
          { status: 404, errorCode: EAGLE_ERROR_CODE.USER_NOT_FOUND, message: '用户不存在' },
          { status: 404 },
        );
  }),

  http.get('*/system/users/:id/roles', ({ params }) => {
    const id = Number(params.id);
    const user = usersState.find((u) => u.id === id);
    return HttpResponse.json(user?.roles ?? []);
  }),

  http.patch('*/system/users/:id/roles', async ({ params, request }) => {
    const id = Number(params.id);
    const body = (await request.json()) as { roleIds: number[] };
    const assigned = rolesState
      .filter((r) => body.roleIds.includes(r.id))
      .map((r) => ({ id: r.id, roleName: r.roleName, roleCode: r.roleCode, status: r.status }));
    usersState = usersState.map((u) => (u.id === id ? { ...u, roles: assigned } : u));
    return new HttpResponse(null, { status: 204 });
  }),

  // ======================== 角色管理 (/system/roles) ========================
  http.get('*/system/roles/query', ({ request }) => {
    const url = new URL(request.url);
    const page = Number(url.searchParams.get('page') ?? 0);
    const size = Number(url.searchParams.get('size') ?? 10);
    const roleName = url.searchParams.get('roleName')?.trim().toLowerCase();
    const status = url.searchParams.get('status')?.trim();
    const filtered = rolesState.filter((r) => {
      if (
        roleName &&
        !r.roleName.toLowerCase().includes(roleName) &&
        !r.roleCode.toLowerCase().includes(roleName)
      ) {
        return false;
      }
      if (status && r.status !== status) {
        return false;
      }
      return true;
    });
    return HttpResponse.json(buildMockSpringPage(filtered, page, size));
  }),

  http.post('*/system/roles', async ({ request }) => {
    const body = (await request.json()) as CreateRoleRequest;
    if (rolesState.some((r) => r.roleCode === body.roleCode)) {
      return HttpResponse.json(
        {
          status: 409,
          errorCode: EAGLE_ERROR_CODE.ROLE_CODE_EXISTS,
          message: `角色编码 ${body.roleCode} 已存在`,
        },
        { status: 409 },
      );
    }
    const created: RoleResponse = {
      id: ++seq,
      roleName: body.roleName,
      roleCode: body.roleCode,
      roleDesc: body.roleDesc ?? null,
      roleType: 'CUSTOM',
      dataScope: 'SELF',
      sortOrder: body.sortOrder ?? 0,
      status: 'ENABLE',
      createTime: new Date().toISOString(),
    };
    rolesState = [created, ...rolesState];
    return HttpResponse.json<RoleResponse>(created, { status: 201 });
  }),

  http.put('*/system/roles/:id', async ({ params, request }) => {
    const id = Number(params.id);
    const body = (await request.json()) as Partial<RoleResponse>;
    rolesState = rolesState.map((r) => (r.id === id ? { ...r, ...body } : r));
    const found = rolesState.find((r) => r.id === id);
    return found
      ? HttpResponse.json(found)
      : HttpResponse.json({ status: 404, message: '角色不存在' }, { status: 404 });
  }),

  http.delete('*/system/roles/:id', ({ params }) => {
    const id = Number(params.id);
    const inUse = membersState.some((m) => m.roleIds.includes(id));
    if (inUse) {
      return HttpResponse.json(
        {
          status: 409,
          errorCode: EAGLE_ERROR_CODE.ROLE_IN_USE,
          message: '该角色正被租户成员引用，无法直接删除',
        },
        { status: 409 },
      );
    }
    rolesState = rolesState.filter((r) => r.id !== id);
    return new HttpResponse(null, { status: 204 });
  }),

  http.patch('*/system/roles/:id/enable', ({ params }) => {
    const id = Number(params.id);
    rolesState = rolesState.map((r) => (r.id === id ? { ...r, status: 'ENABLE' } : r));
    return new HttpResponse(null, { status: 204 });
  }),

  http.patch('*/system/roles/:id/disable', ({ params }) => {
    const id = Number(params.id);
    rolesState = rolesState.map((r) => (r.id === id ? { ...r, status: 'DISABLE' } : r));
    return new HttpResponse(null, { status: 204 });
  }),

  http.put('*/system/roles/:id/data-scope', async ({ params, request }) => {
    const id = Number(params.id);
    const body = (await request.json()) as { scope: string };
    rolesState = rolesState.map((r) => (r.id === id ? { ...r, dataScope: body.scope } : r));
    return new HttpResponse(null, { status: 204 });
  }),

  // ======================== 租户与成员管理 ========================
  http.get('*/system/api/tenants', ({ request }) => {
    const url = new URL(request.url);
    const page = Number(url.searchParams.get('page') ?? 0);
    const size = Number(url.searchParams.get('size') ?? 10);
    return HttpResponse.json(buildMockSpringPage(tenantsState, page, size));
  }),

  http.post('*/system/api/tenants', async ({ request }) => {
    const body = (await request.json()) as {
      tenantId: string;
      name: string;
      domain?: string;
      contactName?: string;
      contactPhone?: string;
      maxMembers?: number;
    };
    const created: TenantResponse = {
      id: ++seq,
      tenantId: body.tenantId,
      name: body.name,
      status: 'ACTIVE',
      domain: body.domain ?? null,
      contactName: body.contactName ?? null,
      contactPhone: body.contactPhone ?? null,
      expireTime: '2028-12-31T23:59:59',
      maxMembers: body.maxMembers ?? 100,
      createTime: new Date().toISOString(),
    };
    tenantsState = [created, ...tenantsState];
    return HttpResponse.json(created, { status: 201 });
  }),

  http.put('*/system/api/tenants/:tenantId', async ({ params, request }) => {
    const tenantId = decodeURIComponent(String(params.tenantId));
    const body = (await request.json()) as Partial<TenantResponse>;
    tenantsState = tenantsState.map((t) => (t.tenantId === tenantId ? { ...t, ...body } : t));
    const found = tenantsState.find((t) => t.tenantId === tenantId);
    return found
      ? HttpResponse.json(found)
      : HttpResponse.json({ status: 404, message: '租户不存在' }, { status: 404 });
  }),

  http.post('*/system/api/tenants/:tenantId/suspend', ({ params }) => {
    const tenantId = decodeURIComponent(String(params.tenantId));
    tenantsState = tenantsState.map((t) =>
      t.tenantId === tenantId ? { ...t, status: 'SUSPENDED' } : t,
    );
    return new HttpResponse(null, { status: 204 });
  }),

  http.post('*/system/api/tenants/:tenantId/activate', ({ params }) => {
    const tenantId = decodeURIComponent(String(params.tenantId));
    tenantsState = tenantsState.map((t) =>
      t.tenantId === tenantId ? { ...t, status: 'ACTIVE' } : t,
    );
    return new HttpResponse(null, { status: 204 });
  }),

  http.get('*/system/api/tenant/members', ({ request }) => {
    const url = new URL(request.url);
    const page = Number(url.searchParams.get('page') ?? 0);
    const size = Number(url.searchParams.get('size') ?? 10);
    return HttpResponse.json(buildMockSpringPage(membersState, page, size));
  }),

  http.post('*/system/api/tenant/members', async ({ request }) => {
    const body = (await request.json()) as {
      accountId: number;
      roleIds: number[];
      owner: boolean;
    };
    const created: TenantMemberResponse = {
      id: ++seq,
      tenantId: 'eagle-hq',
      accountId: body.accountId,
      status: 'ACTIVE',
      owner: body.owner,
      joinedAt: new Date().toISOString(),
      lastActiveAt: null,
      roleIds: body.roleIds,
    };
    membersState = [created, ...membersState];
    return HttpResponse.json(created, { status: 201 });
  }),

  http.put('*/system/api/tenant/members/:accountId/roles', async ({ params, request }) => {
    const accountId = Number(params.accountId);
    const body = (await request.json()) as { roleIds: number[]; owner?: boolean | null };
    membersState = membersState.map((m) =>
      m.accountId === accountId ? { ...m, roleIds: body.roleIds, owner: body.owner ?? m.owner } : m,
    );
    const found = membersState.find((m) => m.accountId === accountId);
    return found
      ? HttpResponse.json(found)
      : HttpResponse.json({ status: 404, message: '成员不存在' }, { status: 404 });
  }),

  http.delete('*/system/api/tenant/members/:accountId', ({ params }) => {
    const accountId = Number(params.accountId);
    const target = membersState.find((m) => m.accountId === accountId);
    const ownersCount = membersState.filter((m) => m.owner).length;
    if (target?.owner && ownersCount <= 1) {
      return HttpResponse.json(
        { status: 409, message: '禁止移除租户最后一名活跃 Owner' },
        { status: 409 },
      );
    }
    membersState = membersState.filter((m) => m.accountId !== accountId);
    return new HttpResponse(null, { status: 204 });
  }),

  // ======================== 审计与登录日志 ========================
  http.get('*/system/logs/query', ({ request }) => {
    const url = new URL(request.url);
    const page = Number(url.searchParams.get('page') ?? 0);
    const size = Number(url.searchParams.get('size') ?? 10);
    const logType = url.searchParams.get('logType')?.trim();
    const status = url.searchParams.get('status')?.trim();
    const username = url.searchParams.get('username')?.trim().toLowerCase();

    const filtered = INITIAL_LOGS.filter((item) => {
      if (logType && item.logType !== logType) return false;
      if (status && item.status !== status) return false;
      if (username && !(item.username ?? '').toLowerCase().includes(username)) return false;
      return true;
    });
    return HttpResponse.json(buildMockSpringPage(filtered, page, size));
  }),

  http.get('*/system/monitor/login-logs', ({ request }) => {
    const url = new URL(request.url);
    const page = Number(url.searchParams.get('page') ?? 0);
    const size = Number(url.searchParams.get('size') ?? 10);
    const status = url.searchParams.get('status')?.trim();
    const filtered = status
      ? INITIAL_LOGIN_LOGS.filter((l) => l.status === status)
      : INITIAL_LOGIN_LOGS;
    return HttpResponse.json({
      todayTotal: 412,
      todayFail: 7,
      todayUniqueUsers: 87,
      page: buildMockSpringPage(filtered, page, size),
    });
  }),

  // ======================== 文件清单与上传下载 (/system/api/files) ========================
  // 严格对齐后端 OpenAPI：GET /api/files/page 返回 StablePageFileMetadataResponse ({ items, page, size, total, totalPages })
  http.get('*/system/api/files/page', ({ request }) => {
    const url = new URL(request.url);
    const page = Number(url.searchParams.get('page') ?? 0);
    const size = Number(url.searchParams.get('size') ?? 10);
    const start = page * size;
    const items = filesState.slice(start, start + size);
    const total = filesState.length;
    const totalPages = Math.max(1, Math.ceil(total / Math.max(size, 1)));
    return HttpResponse.json({
      items,
      page,
      size,
      total,
      totalPages,
    });
  }),

  http.post('*/system/api/files', async ({ request }) => {
    const formData = await request.formData();
    const file = formData.get('file');
    const originalName = file instanceof File ? file.name : 'upload.bin';
    const size = file instanceof File ? file.size : 1024;
    const contentType =
      file instanceof File ? file.type || 'application/octet-stream' : 'application/octet-stream';
    const id = ++seq;
    const record: FileMetadataResponse = {
      id,
      originalName,
      size,
      contentType,
      uploadedBy: '10001',
      url: `/api/files/${id}`,
      uploadedAt: new Date().toISOString(),
    };
    filesState = [record, ...filesState];
    return HttpResponse.json(record, { status: 201 });
  }),

  http.get('*/system/api/files/:id/info', ({ params }) => {
    const id = Number(params.id);
    const found = filesState.find((f) => f.id === id);
    return HttpResponse.json(
      found ?? {
        id,
        originalName: 'report.pdf',
        size: 20480,
        contentType: 'application/pdf',
        uploadedBy: '10001',
        url: `/api/files/${id}`,
        uploadedAt: new Date().toISOString(),
      },
    );
  }),

  http.get('*/system/api/files/:id', () => {
    return new HttpResponse(new Blob(['eagle-mock-file-content'], { type: 'text/plain' }), {
      status: 200,
      headers: {
        'content-type': 'text/plain; charset=utf-8',
        'content-disposition': 'attachment; filename="mock.txt"',
      },
    });
  }),

  http.delete('*/system/api/files/:id', ({ params }) => {
    const id = Number(params.id);
    filesState = filesState.filter((f) => f.id !== id);
    return new HttpResponse(null, { status: 204 });
  }),

  // ======================== 公告管理 (/system/admin/announcements) ========================
  http.get('*/system/admin/announcements', ({ request }) => {
    const url = new URL(request.url);
    const page = Number(url.searchParams.get('page') ?? 0);
    const size = Number(url.searchParams.get('size') ?? 10);
    return HttpResponse.json(buildMockSpringPage(announcementsState, page, size));
  }),

  http.post('*/system/admin/announcements', async ({ request }) => {
    const body = (await request.json()) as {
      category: AnnouncementAdminView['category'];
      title: string;
      content: string;
      targetType: AnnouncementAdminView['targetType'];
      targetFilter?: AnnouncementAdminView['targetFilter'];
    };
    const id = ++seq;
    const now = new Date().toISOString();
    announcementsState = [
      {
        id,
        category: body.category,
        title: body.title,
        content: body.content,
        targetType: body.targetType,
        targetFilter: body.targetFilter ?? { roles: [], tags: [] },
        publishTime: now,
        expireTime: null,
        revoked: false,
        createTime: now,
      },
      ...announcementsState,
    ];
    return HttpResponse.json({ id }, { status: 201 });
  }),

  http.delete('*/system/admin/announcements/:id', ({ params }) => {
    const id = Number(params.id);
    announcementsState = announcementsState.map((a) => (a.id === id ? { ...a, revoked: true } : a));
    return new HttpResponse(null, { status: 204 });
  }),

  // ======================== 认证账号凭据 (/accounts) ========================
  http.post('*/accounts', async ({ request }) => {
    const body = (await request.json()) as {
      username: string;
      name?: string;
      nickname?: string;
      phone?: string;
      email?: string;
    };
    const id = ++seq;
    usersState = [
      {
        id,
        accountId: id,
        username: body.username,
        phone: body.phone ?? null,
        email: body.email ?? null,
        name: body.name ?? null,
        nickname: body.nickname ?? null,
        avatar: null,
        createdAt: new Date().toISOString(),
        lastLoginAt: null,
        online: false,
        loginStatus: 'OFFLINE',
        blacklisted: false,
        blacklistId: null,
        roles: [],
      },
      ...usersState,
    ];
    return HttpResponse.json({ accountId: id }, { status: 201 });
  }),

  http.put('*/accounts/:accountId/password', () => new HttpResponse(null, { status: 204 })),
  http.put('*/accounts/:accountId/phone', () => new HttpResponse(null, { status: 204 })),
  http.patch('*/accounts/:accountId/freeze', ({ params }) => {
    const accountId = Number(params.accountId);
    usersState = usersState.map((u) =>
      u.accountId === accountId ? { ...u, blacklisted: true } : u,
    );
    return new HttpResponse(null, { status: 204 });
  }),
  http.patch('*/accounts/:accountId/unfreeze', ({ params }) => {
    const accountId = Number(params.accountId);
    usersState = usersState.map((u) =>
      u.accountId === accountId ? { ...u, blacklisted: false } : u,
    );
    return new HttpResponse(null, { status: 204 });
  }),
];
