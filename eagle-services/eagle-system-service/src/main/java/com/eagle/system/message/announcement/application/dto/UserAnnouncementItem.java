package com.eagle.system.message.announcement.application.dto;

/**
 * 用户视角公告读模型（公告快照与当前用户已读状态）。
 *
 * @param snapshot 公告有效快照
 * @param read     是否已读
 */
public record UserAnnouncementItem(
        AnnouncementSnapshot snapshot,
        boolean read
) {
}
