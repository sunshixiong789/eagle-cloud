import { httpClient, type SpringPage, type SpringPageQuery } from '@eagle/core';

/** 严格对齐 com.eagle.system.userrole.interfaces.dto.response.AssignedRoleResponse */
export interface AssignedRoleResponse {
  id: number;
  roleName: string;
  roleCode: string;
  status: 'ENABLE' | 'DISABLE' | string | null;
}

/** 严格对齐 com.eagle.system.userrole.interfaces.dto.response.UserResponse */
export interface UserResponse {
  id: number;
  accountId: number;
  username: string;
  phone: string | null;
  email: string | null;
  name: string | null;
  nickname: string | null;
  avatar: string | null;
  createdAt: string;
  lastLoginAt: string | null;
  online: boolean;
  loginStatus: 'ONLINE' | 'OFFLINE' | string | null;
  blacklisted: boolean;
  blacklistId: number | null;
  roles: AssignedRoleResponse[] | null;
}

export interface UserQueryParams extends SpringPageQuery {
  username?: string;
  phone?: string;
  email?: string;
  name?: string;
}

export interface UpdateProfileRequest {
  name?: string;
  nickname?: string;
  avatar?: string;
  email?: string;
}

export interface UpdateUserRequest {
  name?: string;
  nickname?: string;
  avatar?: string;
  email?: string;
}

export const userApi = {
  /** GET /system/users/me */
  getMe(): Promise<UserResponse> {
    return httpClient.get<UserResponse>('/system/users/me');
  },

  /** PUT /system/users/me */
  updateMe(payload: UpdateProfileRequest): Promise<UserResponse> {
    return httpClient.put<UserResponse>('/system/users/me', payload);
  },

  /** GET /system/users/query */
  queryUsers(query: UserQueryParams): Promise<SpringPage<UserResponse>> {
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
    });
  },

  /** PUT /system/users/{id}（仅平台管理员） */
  updateUser(id: number, payload: UpdateUserRequest): Promise<UserResponse> {
    return httpClient.put<UserResponse>(`/system/users/${id}`, payload);
  },

  /** GET /system/users/{id}/roles */
  getUserRoles(id: number): Promise<AssignedRoleResponse[]> {
    return httpClient.get<AssignedRoleResponse[]>(`/system/users/${id}/roles`);
  },

  /** PATCH /system/users/{id}/roles */
  async assignRoles(id: number, roleIds: number[]): Promise<void> {
    await httpClient.patch<void>(`/system/users/${id}/roles`, { roleIds });
  },
};
