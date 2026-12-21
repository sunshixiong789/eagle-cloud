package com.eagle.system.message.announcement.domain.event;

import com.eagle.common.event.BaseEvent;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** 预约落库仅刷新列表缓存，不携带正文。 */
@Getter
public class AnnouncementScheduledEvent extends BaseEvent {
    private final @Nullable Long announcementId;

    public AnnouncementScheduledEvent(@Nullable Long announcementId) {
        this.announcementId = announcementId;
    }
}
