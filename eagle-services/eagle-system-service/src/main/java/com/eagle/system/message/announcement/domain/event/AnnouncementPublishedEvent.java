package com.eagle.system.message.announcement.domain.event;

import com.eagle.common.event.BaseEvent;
import com.eagle.system.message.announcement.domain.model.AnnouncementCategory;
import com.eagle.system.message.announcement.domain.model.TargetType;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

import java.time.LocalDateTime;

/**
 * 公告发布领域事件。
 *
 * <p>由公告聚合在即时发布或预约到点时注册，事务提交后由缓存失效监听器
 * 与实时推送模块订阅处理。
 *
 * <p>通过 {@link #isBroadcastToAll()} 与 {@link #getCategoryName()} 向跨模块订阅方暴露最小语义，
 * 避免外部模块依赖本模块内部枚举。
 *
 * @author sunshixiong
 */
@Getter
public class AnnouncementPublishedEvent extends BaseEvent {

    private final Long announcementId;
    private final AnnouncementCategory category;
    private final TargetType targetType;
    private final String title;
    private final String content;
    private final @Nullable LocalDateTime expireTime;

    public AnnouncementPublishedEvent(Long announcementId, AnnouncementCategory category,
                                      TargetType targetType, String title, String content) {
        this(announcementId, category, targetType, title, content, null);
    }

    public AnnouncementPublishedEvent(Long announcementId, AnnouncementCategory category,
                                      TargetType targetType, String title, String content,
                                      @Nullable LocalDateTime expireTime) {
        this.expireTime = expireTime;
        this.announcementId = announcementId;
        this.category = category;
        this.targetType = targetType;
        this.title = title;
        this.content = content;
    }

    /**
     * 判断该公告是否面向全员实时广播（ROLE/TAG 定向公告不走公共 WebSocket 广播，避免越权泄漏）。
     *
     * @return 为全员公告时返回 {@code true}
     */
    public boolean isBroadcastToAll() {
        return targetType == TargetType.ALL;
    }

    /**
     * 获取公告分类编码字符串，避免跨模块订阅方依赖 {@link AnnouncementCategory} 内部枚举。
     *
     * @return 公告分类名称
     */
    public String getCategoryName() {
        return category.name();
    }

    /**
     * 获取受众类型名称字符串，避免跨模块订阅方依赖 {@link TargetType} 内部枚举。
     *
     * @return 受众类型名称
     */
    public String getTargetTypeName() {
        return targetType.name();
    }
}
