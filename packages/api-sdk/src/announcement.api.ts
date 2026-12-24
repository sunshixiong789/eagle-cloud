import { httpClient, type SpringPage, type SpringPageQuery } from '@eagle/core';
import type { SystemSchemas } from './contract-types';

/** 派生自 OpenAPI 契约：com.eagle.system.message.announcement.interfaces.dto.AnnouncementAdminView */
export type AnnouncementAdminView = SystemSchemas['AnnouncementAdminView'];
export type AnnouncementCategory = AnnouncementAdminView['category'];
export type AnnouncementTargetType = AnnouncementAdminView['targetType'];
export type AnnouncementTargetFilter = SystemSchemas['TargetFilter'];

/** 派生自 OpenAPI 契约：com.eagle.system.message.announcement.interfaces.dto.PublishAnnouncementRequest */
export type PublishAnnouncementRequest = SystemSchemas['PublishAnnouncementRequest'];

export const announcementApi = {
  /** GET /system/admin/announcements */
  listAdmin(
    query: SpringPageQuery,
    signal?: AbortSignal,
  ): Promise<SpringPage<AnnouncementAdminView>> {
    return httpClient.get<SpringPage<AnnouncementAdminView>>('/system/admin/announcements', {
      params: { page: query.page, size: query.size, sort: query.sort ?? 'createTime,desc' },
      signal,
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
