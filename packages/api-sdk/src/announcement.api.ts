import { httpClient, type SpringPage, type SpringPageQuery } from '@eagle/core';

export type AnnouncementCategory = 'SYSTEM' | 'MAINTENANCE' | 'ACTIVITY' | 'POLICY' | 'OTHER';
export type AnnouncementTargetType = 'ALL' | 'ROLE' | 'TAG';

export interface AnnouncementTargetFilter {
  roles?: string[];
  tags?: string[];
}

/** 严格对齐 com.eagle.system.message.announcement.interfaces.dto.AnnouncementAdminView */
export interface AnnouncementAdminView {
  id: number;
  category: AnnouncementCategory;
  title: string;
  content: string;
  targetType: AnnouncementTargetType;
  targetFilter: AnnouncementTargetFilter | null;
  publishTime: string;
  expireTime: string | null;
  revoked: boolean;
  createTime: string;
}

export interface PublishAnnouncementRequest {
  category: AnnouncementCategory;
  title: string;
  content: string;
  targetType: AnnouncementTargetType;
  targetFilter?: AnnouncementTargetFilter | null;
  publishTime?: string | null;
  expireTime?: string | null;
}

export const announcementApi = {
  /** GET /system/admin/announcements */
  listAdmin(query: SpringPageQuery): Promise<SpringPage<AnnouncementAdminView>> {
    return httpClient.get<SpringPage<AnnouncementAdminView>>('/system/admin/announcements', {
      params: { page: query.page, size: query.size, sort: query.sort ?? 'createTime,desc' },
    });
  },

  /** POST /system/admin/announcements */
  publish(payload: PublishAnnouncementRequest): Promise<{ id: number }> {
    return httpClient.post<{ id: number }>('/system/admin/announcements', payload);
  },

  /** DELETE /system/admin/announcements/{id} */
  async revoke(id: number): Promise<void> {
    await httpClient.delete<void>(`/system/admin/announcements/${id}`);
  },
};
