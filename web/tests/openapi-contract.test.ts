import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import {
  accountApi,
  announcementApi,
  authContractClient,
  dashboardApi,
  dictApi,
  EAGLE_ERROR_BY_CODE,
  EAGLE_ERROR_CODE,
  findEagleErrorMeta,
  logApi,
  messageApi,
  monitorApi,
  roleApi,
  smsApi,
  systemContractClient,
  tenantApi,
  userApi,
} from '@eagle/api-sdk';
import { configureHttpClient, EagleApiError, useAuthStore } from '@eagle/core';
import { resetMockHandlersState } from '@eagle/mocks/handlers';
import { mockServer } from '@eagle/mocks/server';
import { afterAll, afterEach, beforeAll, describe, expect, it } from 'vitest';

const rootDir = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');

interface JsonSchema {
  $ref?: string;
  type?: string | string[];
  nullable?: boolean;
  required?: string[];
  properties?: Record<string, JsonSchema>;
  items?: JsonSchema;
  enum?: unknown[];
  anyOf?: JsonSchema[];
  oneOf?: JsonSchema[];
  additionalProperties?: boolean | JsonSchema;
}

interface OpenApiDoc {
  openapi: string;
  paths: Record<string, Record<string, Record<string, unknown>>>;
  components?: {
    schemas?: Record<string, JsonSchema>;
  };
}

function loadSpec(fileName: string): OpenApiDoc {
  const fullPath = path.join(rootDir, 'contracts/openapi', fileName);
  return JSON.parse(fs.readFileSync(fullPath, 'utf8')) as OpenApiDoc;
}

function resolveRef(doc: OpenApiDoc, ref: string): JsonSchema {
  if (!ref.startsWith('#/components/schemas/')) {
    throw new Error(`Unsupported $ref: ${ref}`);
  }
  const name = ref.slice('#/components/schemas/'.length);
  const resolved = doc.components?.schemas?.[name];
  if (!resolved) {
    throw new Error(`Missing schema "${name}" in OpenAPI document`);
  }
  return resolved;
}

/**
 * 轻量 OpenAPI 3.1 JSON Schema 校验器，用于验证 MSW Mock 响应严格对齐后端 OpenAPI 契约。
 */
function validateAgainstSchema(
  doc: OpenApiDoc,
  schema: JsonSchema,
  value: unknown,
  trail = '$',
): string[] {
  if (schema.$ref) {
    return validateAgainstSchema(doc, resolveRef(doc, schema.$ref), value, trail);
  }

  if (Array.isArray(schema.anyOf) && schema.anyOf.length > 0) {
    const branchErrors = schema.anyOf.map((branch) =>
      validateAgainstSchema(doc, branch, value, trail),
    );
    if (branchErrors.some((errs) => errs.length === 0)) {
      return [];
    }
    return [`${trail}: value did not match anyOf branches`];
  }

  const allowedTypes = Array.isArray(schema.type) ? schema.type : schema.type ? [schema.type] : [];
  const allowsNull = schema.nullable === true || allowedTypes.includes('null');

  if (value === null) {
    return allowsNull ? [] : [`${trail}: unexpected null`];
  }

  if (value === undefined) {
    return [];
  }

  if (schema.enum && !schema.enum.includes(value)) {
    return [`${trail}: value ${JSON.stringify(value)} not in enum ${JSON.stringify(schema.enum)}`];
  }

  const nonNullTypes = allowedTypes.filter((t) => t !== 'null');
  if (nonNullTypes.length > 0) {
    const matchesType = nonNullTypes.some((t) => {
      if (t === 'integer') return typeof value === 'number' && Number.isInteger(value);
      if (t === 'number') return typeof value === 'number' && Number.isFinite(value);
      if (t === 'string') return typeof value === 'string';
      if (t === 'boolean') return typeof value === 'boolean';
      if (t === 'array') return Array.isArray(value);
      if (t === 'object') return typeof value === 'object' && !Array.isArray(value);
      return true;
    });
    if (!matchesType) {
      return [
        `${trail}: expected type ${nonNullTypes.join('|')}, got ${Array.isArray(value) ? 'array' : typeof value}`,
      ];
    }
  }

  const errors: string[] = [];

  if (Array.isArray(value) && schema.items) {
    value.forEach((item, idx) => {
      errors.push(
        ...validateAgainstSchema(doc, schema.items as JsonSchema, item, `${trail}[${idx}]`),
      );
    });
    return errors;
  }

  if (typeof value === 'object' && !Array.isArray(value)) {
    const record = value as Record<string, unknown>;
    for (const reqKey of schema.required ?? []) {
      if (!(reqKey in record) || record[reqKey] === undefined) {
        errors.push(`${trail}.${reqKey}: missing required property`);
      }
    }
    if (schema.properties) {
      for (const [propName, propSchema] of Object.entries(schema.properties)) {
        if (propName in record && record[propName] !== undefined) {
          errors.push(
            ...validateAgainstSchema(doc, propSchema, record[propName], `${trail}.${propName}`),
          );
        }
      }
    }
    if (
      schema.additionalProperties &&
      typeof schema.additionalProperties === 'object' &&
      !schema.properties
    ) {
      for (const [k, v] of Object.entries(record)) {
        errors.push(...validateAgainstSchema(doc, schema.additionalProperties, v, `${trail}.${k}`));
      }
    }
  }

  return errors;
}

function getSuccessResponseSchema(
  doc: OpenApiDoc,
  endpointPath: string,
  method: 'get' | 'post' | 'put' | 'patch' | 'delete',
  statusCode = '200',
): JsonSchema {
  const op = doc.paths[endpointPath]?.[method];
  if (!op) {
    throw new Error(`Endpoint ${method.toUpperCase()} ${endpointPath} not found in OpenAPI spec`);
  }
  const responses = op.responses as Record<
    string,
    { content?: Record<string, { schema?: JsonSchema }> }
  >;
  const content = responses?.[statusCode]?.content;
  const media = content?.['application/json'] ?? content?.['*/*'];
  if (!media?.schema) {
    throw new Error(
      `No response schema for ${method.toUpperCase()} ${endpointPath} (${statusCode})`,
    );
  }
  return media.schema;
}

const authSpec = loadSpec('auth.openapi.json');
const systemSpec = loadSpec('system.openapi.json');

beforeAll(() => {
  configureHttpClient({ baseUrl: 'http://localhost:8080' });
  mockServer.listen();
});

afterEach(() => {
  mockServer.resetHandlers();
  resetMockHandlersState();
});

afterAll(() => {
  mockServer.close();
});

describe('OpenAPI 3.1 Contract Governance & MSW Schema Validation', () => {
  it('verifies offline OpenAPI snapshots carry structured x-eagle-* metadata and exclude /internal/**', () => {
    for (const [name, spec] of [
      ['auth', authSpec],
      ['system', systemSpec],
    ] as const) {
      const paths = Object.keys(spec.paths);
      expect(paths.length, `${name} should contain public endpoints`).toBeGreaterThan(0);
      expect(
        paths.filter((p) => p === '/internal' || p.startsWith('/internal/')),
        `${name} must not expose /internal/**`,
      ).toEqual([]);

      for (const [p, item] of Object.entries(spec.paths)) {
        for (const m of ['get', 'post', 'put', 'patch', 'delete'] as const) {
          const op = item[m];
          if (!op) continue;
          expect(op['x-eagle-auth'], `${name} ${m} ${p} missing x-eagle-auth`).toBeDefined();
          expect(op['x-eagle-risk'], `${name} ${m} ${p} missing x-eagle-risk`).toBeDefined();
        }
      }
    }

    // 校验文件上传端点包含幂等与结构化错误码提示
    const uploadOp = systemSpec.paths['/api/files']?.post;
    expect(uploadOp?.['x-eagle-idempotent']).toMatchObject({
      header: 'Idempotency-Key',
      mode: 'HEADER',
    });
    expect(Array.isArray(uploadOp?.['x-eagle-errors'])).toBe(true);

    // 校验公开端点与类级 @PreAuthorize 元数据准确导出
    for (const publicPath of [
      '/accounts/register',
      '/accounts/password/reset',
      '/sms/code',
      '/sms/code/reset',
    ]) {
      expect(
        authSpec.paths[publicPath]?.post?.['x-eagle-auth'],
        `POST ${publicPath} should be marked public`,
      ).toMatchObject({ public: true, authenticated: false });
    }
    expect(systemSpec.paths['/api/tenants']?.get?.['x-eagle-auth']).toMatchObject({
      platformAdmin: true,
      authenticated: true,
    });
    expect(systemSpec.paths['/api/tenant/members']?.get?.['x-eagle-auth']).toMatchObject({
      roles: ['admin'],
      authenticated: true,
    });
    expect(systemSpec.paths['/admin/announcements']?.get?.['x-eagle-auth']).toMatchObject({
      roles: ['admin'],
      authenticated: true,
    });

    // 校验所有对外端点均具备非空 summary，避免暴露裸类名/无摘要契约，并守护 x-eagle-errors 覆盖棘轮
    let errorHintedEndpoints = 0;
    for (const [name, spec] of [
      ['auth', authSpec],
      ['system', systemSpec],
    ] as const) {
      for (const [p, item] of Object.entries(spec.paths)) {
        for (const m of ['get', 'post', 'put', 'patch', 'delete'] as const) {
          const op = item[m];
          if (!op) continue;
          expect(
            typeof op.summary === 'string' && op.summary.trim().length > 0,
            `${name} ${m.toUpperCase()} ${p} missing OpenAPI summary`,
          ).toBe(true);
          if (Array.isArray(op['x-eagle-errors']) && op['x-eagle-errors'].length > 0) {
            errorHintedEndpoints++;
          }
        }
      }
    }
    expect(errorHintedEndpoints).toBeGreaterThanOrEqual(60);

    // 校验 AI 契约索引与错误码常量真源
    expect(fs.existsSync(path.join(rootDir, 'contracts/API_INDEX.md'))).toBe(true);
    expect(findEagleErrorMeta(EAGLE_ERROR_CODE.RECOVERY_EXHAUSTED)?.name).toBe(
      'RECOVERY_EXHAUSTED',
    );
    expect(findEagleErrorMeta(EAGLE_ERROR_CODE.ROLE_IN_USE)?.code).toBe(20020);
    expect(findEagleErrorMeta(EAGLE_ERROR_CODE.TENANT_HEADER_MISMATCH)?.code).toBe(17002);
  });

  it('validates all core MSW mock responses against backend OpenAPI 3.1 schemas', async () => {
    useAuthStore.getState().loginAsDevMock('super_admin');

    const checks: Array<{
      label: string;
      spec: OpenApiDoc;
      endpoint: string;
      method: 'get' | 'post' | 'put' | 'patch' | 'delete';
      status?: string;
      data: unknown;
    }> = [
      {
        label: 'GET /dashboard/stats',
        spec: systemSpec,
        endpoint: '/dashboard/stats',
        method: 'get',
        data: await dashboardApi.getStats(),
      },
      {
        label: 'GET /dashboard/login-trend',
        spec: systemSpec,
        endpoint: '/dashboard/login-trend',
        method: 'get',
        data: await dashboardApi.getLoginTrend(7),
      },
      {
        label: 'GET /dashboard/log-summary',
        spec: systemSpec,
        endpoint: '/dashboard/log-summary',
        method: 'get',
        data: await dashboardApi.getLogSummary(),
      },
      {
        label: 'GET /dicts',
        spec: systemSpec,
        endpoint: '/dicts',
        method: 'get',
        data: await dictApi.queryDicts({ page: 0, size: 10 }),
      },
      {
        label: 'GET /dicts/{dictId}/items',
        spec: systemSpec,
        endpoint: '/dicts/{dictId}/items',
        method: 'get',
        data: await dictApi.queryDictItems(1),
      },
      {
        label: 'GET /messages',
        spec: systemSpec,
        endpoint: '/messages',
        method: 'get',
        data: await messageApi.list({ page: 0, size: 20 }),
      },
      {
        label: 'GET /monitor/services',
        spec: systemSpec,
        endpoint: '/monitor/services',
        method: 'get',
        data: await monitorApi.listServices(),
      },
      {
        label: 'GET /monitor/online-users',
        spec: systemSpec,
        endpoint: '/monitor/online-users',
        method: 'get',
        data: await monitorApi.listOnlineUsers(0, 20),
      },
      {
        label: 'GET /users/me',
        spec: systemSpec,
        endpoint: '/users/me',
        method: 'get',
        data: await userApi.getMe(),
      },
      {
        label: 'GET /users/query',
        spec: systemSpec,
        endpoint: '/users/query',
        method: 'get',
        data: await userApi.queryUsers({ page: 0, size: 10 }),
      },
      {
        label: 'GET /roles/query',
        spec: systemSpec,
        endpoint: '/roles/query',
        method: 'get',
        data: await roleApi.queryRoles({ page: 0, size: 10 }),
      },
      {
        label: 'GET /api/tenants/mine',
        spec: systemSpec,
        endpoint: '/api/tenants/mine',
        method: 'get',
        data: await tenantApi.listMyTenants(),
      },
      {
        label: 'GET /api/tenants',
        spec: systemSpec,
        endpoint: '/api/tenants',
        method: 'get',
        data: await tenantApi.listTenants({ page: 0, size: 10 }),
      },
      {
        label: 'GET /api/tenant/members',
        spec: systemSpec,
        endpoint: '/api/tenant/members',
        method: 'get',
        data: await tenantApi.listMembers({ page: 0, size: 10 }),
      },
      {
        label: 'GET /logs/query',
        spec: systemSpec,
        endpoint: '/logs/query',
        method: 'get',
        data: await logApi.queryLogs({ page: 0, size: 10 }),
      },
      {
        label: 'GET /monitor/login-logs',
        spec: systemSpec,
        endpoint: '/monitor/login-logs',
        method: 'get',
        data: await logApi.queryLoginLogs({ page: 0, size: 10 }),
      },
      {
        label: 'GET /api/files/page',
        spec: systemSpec,
        endpoint: '/api/files/page',
        method: 'get',
        // 直接校验 MSW 原始返回体对齐后端 StablePageFileMetadataResponse ({ items, page, size, total, totalPages })
        data: await systemContractClient.get('/api/files/page', {
          query: { page: 0, size: 10 },
        }),
      },
      {
        label: 'GET /admin/announcements',
        spec: systemSpec,
        endpoint: '/admin/announcements',
        method: 'get',
        data: await announcementApi.listAdmin({ page: 0, size: 10 }),
      },
      {
        label: 'POST /accounts',
        spec: authSpec,
        endpoint: '/accounts',
        method: 'post',
        status: '201',
        data: await accountApi.createAccount({
          username: 'contract_tester',
          password: 'Password123!',
          name: '契约测试员',
        }),
      },
    ];

    const failures: string[] = [];
    for (const item of checks) {
      const schema = getSuccessResponseSchema(
        item.spec,
        item.endpoint,
        item.method,
        item.status ?? '200',
      );
      const errs = validateAgainstSchema(item.spec, schema, item.data);
      if (errs.length > 0) {
        failures.push(`${item.label}:\n  ${errs.join('\n  ')}`);
      }
    }

    expect(failures).toEqual([]);
  });

  it('supports typed systemContractClient & authContractClient calls end-to-end', async () => {
    useAuthStore.getState().loginAsDevMock('super_admin');

    const me = await systemContractClient.get('/users/me');
    expect(me.username).toBe('super_admin');

    const roles = await systemContractClient.get('/users/{id}/roles', {
      path: { id: me.id },
    });
    expect(Array.isArray(roles)).toBe(true);

    const created = await authContractClient.post('/accounts', {
      body: {
        username: 'typed_client_user',
        password: 'Password123!',
      },
    });
    expect(typeof (created as { accountId: number }).accountId).toBe('number');
  });

  it('validates write/mutation MSW endpoints against OpenAPI 3.1 schemas and status codes', async () => {
    useAuthStore.getState().loginAsDevMock('super_admin');

    const updatedMe = await userApi.updateMe({ name: '陈鹰（契约测试）', nickname: '超管' });
    const createdRole = await roleApi.createRole({
      roleName: '契约校验角色',
      roleCode: 'contract_auditor',
      roleDesc: 'OpenAPI 写契约自动验证',
      sortOrder: 50,
    });
    const updatedRole = await roleApi.updateRole(createdRole.id, {
      roleName: '契约校验角色-更新',
      roleDesc: '更新说明',
      sortOrder: 51,
    });
    const createdTenant = await tenantApi.createTenant({
      tenantId: 'contract-lab',
      name: '契约验证租户',
      maxMembers: 100,
    });
    const updatedTenant = await tenantApi.updateTenant(createdTenant.tenantId, {
      name: '契约验证租户-更新',
      maxMembers: 200,
    });
    const createdAnnouncement = await announcementApi.publish({
      title: '契约测试公告',
      content: '用于验证 POST /admin/announcements 响应结构符合 OpenAPI 3.1 规范。',
      category: 'SYSTEM',
      targetType: 'ALL',
      expireTime: '2027-01-01T00:00:00',
    });

    const writeChecks: Array<{
      label: string;
      spec: OpenApiDoc;
      endpoint: string;
      method: 'post' | 'put' | 'patch';
      status?: string;
      data: unknown;
    }> = [
      {
        label: 'PUT /users/me',
        spec: systemSpec,
        endpoint: '/users/me',
        method: 'put',
        data: updatedMe,
      },
      {
        label: 'POST /roles',
        spec: systemSpec,
        endpoint: '/roles',
        method: 'post',
        status: '201',
        data: createdRole,
      },
      {
        label: 'PUT /roles/{id}',
        spec: systemSpec,
        endpoint: '/roles/{id}',
        method: 'put',
        data: updatedRole,
      },
      {
        label: 'POST /api/tenants',
        spec: systemSpec,
        endpoint: '/api/tenants',
        method: 'post',
        status: '201',
        data: createdTenant,
      },
      {
        label: 'PUT /api/tenants/{tenantId}',
        spec: systemSpec,
        endpoint: '/api/tenants/{tenantId}',
        method: 'put',
        data: updatedTenant,
      },
      {
        label: 'POST /admin/announcements',
        spec: systemSpec,
        endpoint: '/admin/announcements',
        method: 'post',
        data: createdAnnouncement,
      },
    ];

    const failures: string[] = [];
    for (const item of writeChecks) {
      const schema = getSuccessResponseSchema(
        item.spec,
        item.endpoint,
        item.method,
        item.status ?? '200',
      );
      const errs = validateAgainstSchema(item.spec, schema, item.data);
      if (errs.length > 0) {
        failures.push(`${item.label}:\n  ${errs.join('\n  ')}`);
      }
    }
    expect(failures).toEqual([]);

    // 校验无响应体或状态流转类写端点
    await expect(roleApi.deleteRole(createdRole.id)).resolves.toBeUndefined();
    await expect(
      accountApi.freezeAccount(10028, { reason: 'ADMIN', remark: 'contract-test' }),
    ).resolves.toBeUndefined();
    await expect(accountApi.unfreezeAccount(10028)).resolves.toBeUndefined();
    await expect(smsApi.sendCode('13800001234')).resolves.toBeUndefined();
  });

  it('returns structured EagleApiError codes aligned with backend error-codes.json catalog', async () => {
    useAuthStore.getState().loginAsDevMock('super_admin');

    let caught: unknown;
    try {
      // 删除已分配给用户的角色应触发 ROLE_IN_USE (20020)
      await roleApi.deleteRole(1);
    } catch (err) {
      caught = err;
    }

    expect(caught).toBeInstanceOf(EagleApiError);
    const apiErr = caught as EagleApiError;
    expect(apiErr.status).toBe(409);
    expect(apiErr.errorCode).toBe(EAGLE_ERROR_CODE.ROLE_IN_USE);
    expect(apiErr.errorCode !== undefined && apiErr.errorCode in EAGLE_ERROR_BY_CODE).toBe(true);
  });
});
