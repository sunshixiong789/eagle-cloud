import { httpClient } from '@eagle/core';

export interface ServiceInstanceInfo {
  instanceId: string;
  host: string;
  port: number;
  metadata?: Record<string, string>;
}

/** 严格对齐 com.eagle.system.operations.interfaces.dto.response.ServiceStatusResponse */
export interface ServiceStatusResponse {
  serviceId: string;
  displayName: string;
  status: 'UP' | 'DOWN' | string;
  healthStatus: string | null;
  healthyCount: number;
  instances: ServiceInstanceInfo[];
  cpuUsage: number | null;
  memUsed: number | null;
  memMax: number | null;
}

/** 严格对齐 com.eagle.system.operations.interfaces.dto.response.OnlineUserResponse */
export interface OnlineUserResponse {
  tokenId: string;
  userId: number | null;
  username: string;
  ip: string;
  loginTime: string;
  lastActiveTime: string;
  browser: string;
  os: string;
}

/** 严格对齐 com.eagle.system.operations.interfaces.dto.response.OnlineUserListResponse */
export interface OnlineUserListResponse {
  totalCount: number;
  users: OnlineUserResponse[];
}

export const monitorApi = {
  /** GET /system/monitor/services（要求 @eagleAuthz.isPlatformAdmin()） */
  listServices(): Promise<ServiceStatusResponse[]> {
    return httpClient.get<ServiceStatusResponse[]>('/system/monitor/services');
  },

  /** GET /system/monitor/online-users（要求 hasRole('admin')） */
  listOnlineUsers(page = 0, size = 50): Promise<OnlineUserListResponse> {
    return httpClient.get<OnlineUserListResponse>('/system/monitor/online-users', {
      params: { page, size },
    });
  },

  /** DELETE /system/monitor/online-users/{tokenId}（按 JWT JTI 强制下线） */
  async forceLogout(tokenId: string): Promise<void> {
    await httpClient.delete<void>(`/system/monitor/online-users/${encodeURIComponent(tokenId)}`);
  },
};
