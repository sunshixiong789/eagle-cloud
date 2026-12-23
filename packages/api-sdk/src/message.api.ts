import { httpClient, type SpringPage, type SpringPageQuery } from '@eagle/core';

/** 严格对齐 com.eagle.system.message.interfaces.dto.UserMessageResponse */
export interface UserMessageResponse {
  id: number;
  category: 'SYSTEM' | 'ANNOUNCEMENT' | 'BUSINESS' | string;
  title: string;
  content: string;
  isRead: boolean;
  createTime: string;
}

export const messageApi = {
  /** GET /system/messages */
  list(query: SpringPageQuery = { page: 0, size: 20 }): Promise<SpringPage<UserMessageResponse>> {
    return httpClient.get<SpringPage<UserMessageResponse>>('/system/messages', {
      params: { page: query.page, size: query.size },
    });
  },

  /** GET /system/messages/unread-count */
  unreadCount(): Promise<{ count: number }> {
    return httpClient.get<{ count: number }>('/system/messages/unread-count');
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
