import { httpClient, type SpringPage, type SpringPageQuery } from '@eagle/core';

export type DataScopeType = 'ALL' | 'CUSTOM' | 'DEPT' | 'DEPT_AND_CHILD' | 'SELF';

/** 严格对齐 com.eagle.system.userrole.interfaces.dto.response.RoleResponse */
export interface RoleResponse {
  id: number;
  roleName: string;
  roleCode: string;
  roleDesc: string | null;
  roleType: string | null;
  dataScope: DataScopeType | string | null;
  sortOrder: number;
  status: 'ENABLE' | 'DISABLE' | string | null;
  createTime: string;
}

export interface RoleQueryParams extends SpringPageQuery {
  roleName?: string;
  roleCode?: string;
  status?: string;
}

export interface CreateRoleRequest {
  roleName: string;
  roleCode: string;
  roleDesc?: string;
  sortOrder: number;
}

export interface UpdateRoleRequest {
  roleName: string;
  roleDesc?: string;
  sortOrder: number;
}

export const roleApi = {
  /** GET /system/roles/query */
  queryRoles(query: RoleQueryParams): Promise<SpringPage<RoleResponse>> {
    return httpClient.get<SpringPage<RoleResponse>>('/system/roles/query', {
      params: {
        page: query.page,
        size: query.size,
        sort: query.sort,
        roleName: query.roleName || undefined,
        roleCode: query.roleCode || undefined,
        status: query.status || undefined,
      },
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

  /** DELETE /system/roles/{id}（被成员引用时后端返回 409 20020） */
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
