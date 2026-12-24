import { httpClient, type SpringPage, type SpringPageQuery } from '@eagle/core';
import type { SystemSchemas } from './contract-types';

/** 派生自 OpenAPI 契约：com.eagle.system.message.interfaces.dto.UserMessageResponse */
export type UserMessageResponse = SystemSchemas['UserMessageResponse'];

export const messageApi = {
  /** GET /system/messages */
  list(
    query: SpringPageQuery = { page: 0, size: 20 },
    signal?: AbortSignal,
  ): Promise<SpringPage<UserMessageResponse>> {
    return httpClient.get<SpringPage<UserMessageResponse>>('/system/messages', {
      params: { page: query.page, size: query.size },
      signal,
    });
  },

  /** GET /system/messages/unread-count */
  unreadCount(signal?: AbortSignal): Promise<{ count: number }> {
    return httpClient.get<{ count: number }>('/system/messages/unread-count', { signal });
  },

  /** PATCH /system/messages/{id}/read */
  async markRead(id: number): Promise<void> {
    await httpClient.patch<void>(`/system/messages/${id}/read`);
  },

  /** PATCH /system/messages/read-all */
  markAllRead(): Promise<{ updated: number }> {
    return httpClient.patch<{ updated: number }>('/system/messages/read-all');
  },
};
