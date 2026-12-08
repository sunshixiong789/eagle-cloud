package com.eagle.system.message.announcement.application.command;

import com.eagle.system.message.announcement.domain.model.AnnouncementCategory;
import com.eagle.system.message.announcement.domain.model.TargetFilter;
import com.eagle.system.message.announcement.domain.model.TargetType;
import org.jspecify.annotations.Nullable;

import java.time.LocalDateTime;

/**
 * 后台发布公告命令。
 */
public record PublishAnnouncementCommand(
        AnnouncementCategory category,
        String title,
        String content,
        TargetType targetType,
        @Nullable TargetFilter targetFilter,
        @Nullable LocalDateTime publishTime,
        @Nullable LocalDateTime expireTime
) {
}
