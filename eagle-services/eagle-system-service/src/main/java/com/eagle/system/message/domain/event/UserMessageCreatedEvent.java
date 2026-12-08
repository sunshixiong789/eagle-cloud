package com.eagle.system.message.domain.event;

import com.eagle.common.event.BaseEvent;
import com.eagle.system.message.domain.model.MessageCategory;
import lombok.Getter;

/**
 * UserMessage 已落库的领域事件。
 *
 * <p>在首次持久化后由 {@code UserMessage} 的 {@code @PostPersist} 自动注册到聚合根，
 * 事务提交后由实时推送模块监听并执行 WebSocket 推送。
 *
 * <p>本事件**不发布到 MQ**——仅在本进程内通过 Spring 应用事件机制传递，
 * 因此不视为跨服务集成事件，schema 可自由演进。
 *
 * @author sunshixiong
 */
@Getter
public class UserMessageCreatedEvent extends BaseEvent {

    private final Long messageId;
    private final Long userId;
    private final MessageCategory category;
    private final String title;
    private final String content;

    public UserMessageCreatedEvent(Long messageId, Long userId, MessageCategory category,
                                   String title, String content) {
        this.messageId = messageId;
        this.userId = userId;
        this.category = category;
        this.title = title;
        this.content = content;
    }

    /**
     * 获取消息分类编码字符串，避免跨模块订阅方依赖 {@link MessageCategory} 内部枚举。
     *
     * @return 消息分类名称
     */
    public String getCategoryName() {
        return category.name();
    }
}
