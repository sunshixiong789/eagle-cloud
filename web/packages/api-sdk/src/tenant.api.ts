import { httpClient, type SpringPage, type SpringPageQuery, type TenantOption } from '@eagle/core';
import type { SystemSchemas } from './contract-types';

/** 派生自 OpenAPI 契约：com.eagle.system.tenant.interfaces.dto.response.TenantResponse */
export type TenantResponse = SystemSchemas['TenantResponse'];

/** 派生自 OpenAPI 契约：com.eagle.system.tenant.interfaces.dto.response.TenantMemberResponse */
export type TenantMemberResponse = SystemSchemas['TenantMemberResponse'];

/** 派生自 OpenAPI 契约：com.eagle.system.tenant.interfaces.dto.request.CreateTenantRequest */
export type CreateTenantRequest = SystemSchemas['CreateTenantRequest'];

/** 派生自 OpenAPI 契约：com.eagle.system.tenant.interfaces.dto.request.UpdateTenantRequest */
export type UpdateTenantRequest = SystemSchemas['UpdateTenantRequest'];

/** 派生自 OpenAPI 契约：com.eagle.system.tenant.interfaces.dto.request.AddTenantMemberRequest */
export type AddTenantMemberRequest = SystemSchemas['AddTenantMemberRequest'];

/** 派生自 OpenAPI 契约：com.eagle.system.tenant.interfaces.dto.request.UpdateTenantMemberRolesRequest */
export type UpdateTenantMemberRolesRequest = SystemSchemas['UpdateTenantMemberRolesRequest'];

export const tenantApi = {
  /** GET /system/api/tenants/mine */
  listMyTenants(signal?: AbortSignal): Promise<TenantOption[]> {
    return httpClient.get<TenantOption[]>('/system/api/tenants/mine', { signal });
  },

  /** GET /system/api/tenants（仅平台管理员） */
  listTenants(query: SpringPageQuery, signal?: AbortSignal): Promise<SpringPage<TenantResponse>> {
    return httpClient.get<SpringPage<TenantResponse>>('/system/api/tenants', {
      params: { page: query.page, size: query.size, sort: query.sort },
      signal,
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
  listMembers(
    query: SpringPageQuery,
    signal?: AbortSignal,
  ): Promise<SpringPage<TenantMemberResponse>> {
    return httpClient.get<SpringPage<TenantMemberResponse>>('/system/api/tenant/members', {
      params: { page: query.page, size: query.size, sort: query.sort },
      signal,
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
