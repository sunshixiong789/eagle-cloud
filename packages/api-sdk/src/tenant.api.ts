import { httpClient, type SpringPage, type SpringPageQuery, type TenantOption } from '@eagle/core';

/** 严格对齐 com.eagle.system.tenant.interfaces.dto.response.TenantResponse */
export interface TenantResponse {
  id: number | null;
  tenantId: string;
  name: string;
  status: 'ACTIVE' | 'SUSPENDED' | 'CLOSED' | string;
  domain: string | null;
  contactName: string | null;
  contactPhone: string | null;
  expireTime: string | null;
  maxMembers: number | null;
  createTime: string | null;
}

/** 严格对齐 com.eagle.system.tenant.interfaces.dto.response.TenantMemberResponse */
export interface TenantMemberResponse {
  id: number | null;
  tenantId: string;
  accountId: number;
  status: 'ACTIVE' | 'REMOVED' | string;
  owner: boolean;
  joinedAt: string;
  lastActiveAt: string | null;
  roleIds: number[];
}

export interface CreateTenantRequest {
  tenantId: string;
  name: string;
  domain?: string;
  contactName?: string;
  contactPhone?: string;
  expireTime?: string;
  maxMembers?: number;
  ownerAccountId?: number;
}

export interface UpdateTenantRequest {
  name: string;
  domain?: string;
  contactName?: string;
  contactPhone?: string;
  expireTime?: string;
  maxMembers?: number;
}

export interface AddTenantMemberRequest {
  accountId: number;
  roleIds: number[];
  owner: boolean;
}

export interface UpdateTenantMemberRolesRequest {
  roleIds: number[];
  owner?: boolean | null;
}

export const tenantApi = {
  /** GET /system/api/tenants/mine */
  listMyTenants(): Promise<TenantOption[]> {
    return httpClient.get<TenantOption[]>('/system/api/tenants/mine');
  },

  /** GET /system/api/tenants（仅平台管理员） */
  listTenants(query: SpringPageQuery): Promise<SpringPage<TenantResponse>> {
    return httpClient.get<SpringPage<TenantResponse>>('/system/api/tenants', {
      params: { page: query.page, size: query.size, sort: query.sort },
    });
  },

  /** POST /system/api/tenants（仅平台管理员） */
  createTenant(payload: CreateTenantRequest): Promise<TenantResponse> {
    return httpClient.post<TenantResponse>('/system/api/tenants', payload);
  },

  /** PUT /system/api/tenants/{tenantId}（仅平台管理员） */
  updateTenant(tenantId: string, payload: UpdateTenantRequest): Promise<TenantResponse> {
    return httpClient.put<TenantResponse>(
      `/system/api/tenants/${encodeURIComponent(tenantId)}`,
      payload,
    );
  },

  /** POST /system/api/tenants/{tenantId}/suspend */
  async suspendTenant(tenantId: string): Promise<void> {
    await httpClient.post<void>(`/system/api/tenants/${encodeURIComponent(tenantId)}/suspend`);
  },

  /** POST /system/api/tenants/{tenantId}/activate */
  async activateTenant(tenantId: string): Promise<void> {
    await httpClient.post<void>(`/system/api/tenants/${encodeURIComponent(tenantId)}/activate`);
  },

  /** GET /system/api/tenant/members（当前租户成员分页） */
  listMembers(query: SpringPageQuery): Promise<SpringPage<TenantMemberResponse>> {
    return httpClient.get<SpringPage<TenantMemberResponse>>('/system/api/tenant/members', {
      params: { page: query.page, size: query.size, sort: query.sort },
    });
  },

  /** POST /system/api/tenant/members */
  addMember(payload: AddTenantMemberRequest): Promise<TenantMemberResponse> {
    return httpClient.post<TenantMemberResponse>('/system/api/tenant/members', payload);
  },

  /** PUT /system/api/tenant/members/{accountId}/roles */
  updateMemberRoles(
    accountId: number,
    payload: UpdateTenantMemberRolesRequest,
  ): Promise<TenantMemberResponse> {
    return httpClient.put<TenantMemberResponse>(
      `/system/api/tenant/members/${accountId}/roles`,
      payload,
    );
  },

  /** DELETE /system/api/tenant/members/{accountId} */
  async removeMember(accountId: number): Promise<void> {
    await httpClient.delete<void>(`/system/api/tenant/members/${accountId}`);
  },
};
