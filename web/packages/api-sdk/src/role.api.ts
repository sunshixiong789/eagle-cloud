import { httpClient, type SpringPage, type SpringPageQuery } from '@eagle/core';
import type { SystemSchemas } from './contract-types';

/** 派生自 OpenAPI 契约：ScopeRequest.scope */
export type DataScopeType = NonNullable<SystemSchemas['ScopeRequest']['scope']>;

/** 派生自 OpenAPI 契约：com.eagle.system.userrole.interfaces.dto.response.RoleResponse */
export type RoleResponse = SystemSchemas['RoleResponse'];

export interface RoleQueryParams extends SpringPageQuery {
  roleName?: string;
  roleCode?: string;
  status?: string;
}

/** 派生自 OpenAPI 契约：com.eagle.system.userrole.interfaces.dto.request.CreateRoleRequest */
export type CreateRoleRequest = SystemSchemas['CreateRoleRequest'];

/** 派生自 OpenAPI 契约：com.eagle.system.userrole.interfaces.dto.request.UpdateRoleRequest */
export type UpdateRoleRequest = SystemSchemas['UpdateRoleRequest'];

export const roleApi = {
  /** GET /system/roles/query */
  queryRoles(query: RoleQueryParams, signal?: AbortSignal): Promise<SpringPage<RoleResponse>> {
    return httpClient.get<SpringPage<RoleResponse>>('/system/roles/query', {
      params: {
        page: query.page,
        size: query.size,
        sort: query.sort,
        roleName: query.roleName || undefined,
        roleCode: query.roleCode || undefined,
        status: query.status || undefined,
      },
      signal,
    });
  },

  /** POST /system/roles */
  createRole(payload: CreateRoleRequest): Promise<RoleResponse> {
    return httpClient.post<RoleResponse>('/system/roles', payload);
  },

  /** PUT /system/roles/{id} */
  updateRole(id: number, payload: UpdateRoleRequest): Promise<RoleResponse> {
    return httpClient.put<RoleResponse>(`/system/roles/${id}`, payload);
  },

  /** DELETE /system/roles/{id}（被成员引用时后端返回 409 ROLE_IN_USE=20020） */
  async deleteRole(id: number): Promise<void> {
    await httpClient.delete<void>(`/system/roles/${id}`);
  },

  /** PATCH /system/roles/{id}/enable */
  async enableRole(id: number): Promise<void> {
    await httpClient.patch<void>(`/system/roles/${id}/enable`);
  },

  /** PATCH /system/roles/{id}/disable */
  async disableRole(id: number): Promise<void> {
    await httpClient.patch<void>(`/system/roles/${id}/disable`);
  },

  /** PUT /system/roles/{id}/data-scope */
  async configureDataScope(id: number, scope: DataScopeType, owners: number[] = []): Promise<void> {
    await httpClient.put<void>(`/system/roles/${id}/data-scope`, { scope, owners });
  },
};
