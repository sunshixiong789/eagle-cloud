package com.eagle.system.message.announcement.domain.event;

import com.eagle.common.event.BaseEvent;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/**
 * 公告撤回领域事件。
 *
 * <p>由 {@code Announcement#revoke()} 注册到聚合根，事务提交后触发有效公告缓存失效，
 * 避免事务内清缓存导致的并发脏数据回填。
 */
@Getter
public class AnnouncementRevokedEvent extends BaseEvent {

    private final @Nullable Long announcementId;

    public AnnouncementRevokedEvent(@Nullable Long announcementId) {
        this.announcementId = announcementId;
    }
}
