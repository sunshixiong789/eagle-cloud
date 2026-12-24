import { systemContractClient } from './contract-client';
import type { SystemSchemas } from './contract-types';

/** 派生自 OpenAPI 契约：com.eagle.system.operations.interfaces.dto.response.ServiceInstanceInfo */
export type ServiceInstanceInfo = SystemSchemas['ServiceInstanceInfo'];

/** 派生自 OpenAPI 契约：com.eagle.system.operations.interfaces.dto.response.ServiceStatusResponse */
export type ServiceStatusResponse = SystemSchemas['ServiceStatusResponse'];

/** 派生自 OpenAPI 契约：com.eagle.system.operations.interfaces.dto.response.OnlineUserResponse */
export type OnlineUserResponse = SystemSchemas['OnlineUserResponse'];

/** 派生自 OpenAPI 契约：com.eagle.system.operations.interfaces.dto.response.OnlineUserListResponse */
export type OnlineUserListResponse = SystemSchemas['OnlineUserListResponse'];

export const monitorApi = {
  /** GET /system/monitor/services（要求 @eagleAuthz.isPlatformAdmin()） */
  listServices(signal?: AbortSignal): Promise<ServiceStatusResponse[]> {
    return systemContractClient.get('/monitor/services', { signal });
  },

  /** GET /system/monitor/online-users（要求 hasRole('admin')） */
  listOnlineUsers(page = 0, size = 50, signal?: AbortSignal): Promise<OnlineUserListResponse> {
    return systemContractClient.get('/monitor/online-users', {
      query: { page, size },
      signal,
    });
  },

  /** DELETE /system/monitor/online-users/{tokenId}（按 JWT JTI 强制下线） */
  async forceLogout(tokenId: string): Promise<void> {
    await systemContractClient.delete('/monitor/online-users/{tokenId}', {
      path: { tokenId },
    });
  },
};
