import { httpClient, type SpringPage, type SpringPageQuery } from '@eagle/core';
import type { SystemSchemas } from './contract-types';

/** 派生自 OpenAPI 契约：com.eagle.system.userrole.interfaces.dto.response.AssignedRoleResponse */
export type AssignedRoleResponse = SystemSchemas['AssignedRoleResponse'];

/** 派生自 OpenAPI 契约：com.eagle.system.userrole.interfaces.dto.response.UserResponse */
export type UserResponse = SystemSchemas['UserResponse'];

export interface UserQueryParams extends SpringPageQuery {
  username?: string;
  phone?: string;
  email?: string;
  name?: string;
}

/** 派生自 OpenAPI 契约：com.eagle.system.userrole.interfaces.dto.request.UpdateProfileRequest */
export type UpdateProfileRequest = SystemSchemas['UpdateProfileRequest'];

/** 派生自 OpenAPI 契约：com.eagle.system.userrole.interfaces.dto.request.UpdateUserRequest */
export type UpdateUserRequest = SystemSchemas['UpdateUserRequest'];

export const userApi = {
  /** GET /system/users/me */
  getMe(signal?: AbortSignal): Promise<UserResponse> {
    return httpClient.get<UserResponse>('/system/users/me', { signal });
  },

  /** PUT /system/users/me */
  updateMe(payload: UpdateProfileRequest): Promise<UserResponse> {
    return httpClient.put<UserResponse>('/system/users/me', payload);
  },

  /** GET /system/users/query */
  queryUsers(query: UserQueryParams, signal?: AbortSignal): Promise<SpringPage<UserResponse>> {
    return httpClient.get<SpringPage<UserResponse>>('/system/users/query', {
      params: {
        page: query.page,
        size: query.size,
        sort: query.sort,
        username: query.username || undefined,
        phone: query.phone || undefined,
        email: query.email || undefined,
        name: query.name || undefined,
      },
      signal,
    });
  },

  /** PUT /system/users/{id}（仅平台管理员） */
  updateUser(id: number, payload: UpdateUserRequest): Promise<UserResponse> {
    return httpClient.put<UserResponse>(`/system/users/${id}`, payload);
  },

  /** GET /system/users/{id}/roles */
  getUserRoles(id: number, signal?: AbortSignal): Promise<AssignedRoleResponse[]> {
    return httpClient.get<AssignedRoleResponse[]>(`/system/users/${id}/roles`, { signal });
  },

  /** PATCH /system/users/{id}/roles */
  async assignRoles(id: number, roleIds: number[]): Promise<void> {
    await httpClient.patch<void>(`/system/users/${id}/roles`, { roleIds });
  },
};
