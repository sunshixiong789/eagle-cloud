package com.eagle.system.message.domain.model;

import com.eagle.datajpa.base.TenantBaseAggregateRoot;
import com.eagle.system.message.domain.event.UserMessageCreatedEvent;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Index;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/**
 * 站内消息聚合根（充血模型）。
 *
 * <p>表 {@code user_message} 是平台级共享表，仅含 {@code user_id} 引用，
 * 不与任何业务表 JOIN——保证未来拆出独立 message-service 时整表迁移即可。
 *
 * <p>{@code (tenant_id, biz_key)} 唯一约束承担租户内幂等去重职责，避免 RocketMQ 重投递造成重复落库。
 *
 * @author sunshixiong
 */
@Entity
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Table(name = "user_message", comment = "站内消息表",
        uniqueConstraints = {
                @UniqueConstraint(name = "uk_user_message_tenant_biz_key", columnNames = {"tenant_id", "biz_key"})
        },
        indexes = {
                @Index(name = "idx_user_message_tenant_user_id", columnList = "tenant_id, user_id"),
                @Index(name = "idx_user_message_tenant_user_unread", columnList = "tenant_id, user_id, is_read")
        })
public class UserMessage extends TenantBaseAggregateRoot<UserMessage> {

    @Column(name = "user_id", nullable = false, comment = "接收用户 ID")
    private Long userId;

    @Enumerated(EnumType.STRING)
    @Column(name = "category", nullable = false, length = 20, comment = "消息分类")
    private MessageCategory category;

    @Column(name = "title", nullable = false, length = 200, comment = "标题")
    private String title;

    @Column(name = "content", nullable = false, columnDefinition = "TEXT", comment = "正文")
    private String content;

    @Column(name = "is_read", nullable = false, comment = "是否已读")
    private boolean isRead;

    @Nullable
    @Column(name = "biz_key", length = 128, comment = "业务幂等键")
    private String bizKey;

    /**
     * 创建一条新消息（未读状态），首次持久化后由 {@link #onPostPersist()} 自动注册创建事件。
     */
    public static UserMessage create(Long userId, MessageCategory category, String title,
                                     String content, @Nullable String bizKey) {
        UserMessage m = new UserMessage();
        m.userId = userId;
        m.category = category;
        m.title = title;
        m.content = content;
        m.isRead = false;
        m.bizKey = bizKey;
        return m;
    }

    /**
     * 首次 INSERT 后自动注册创建事件，此时 ID 已由数据库分配，由 Spring Data 在 {@code save()} 期间发布。
     */
    @PostPersist
    private void onPostPersist() {
        registerEvent(new UserMessageCreatedEvent(getId(), userId, category, title, content));
    }

    /** 已读状态可变，接收人、分类、标题和正文必须与首次投递完全一致。 */
    public boolean matchesDelivery(Long recipient, MessageCategory type, String subject, String body) {
        return userId.equals(recipient) && category == type && title.equals(subject) && content.equals(body);
    }

    public void markRead() {
        this.isRead = true;
    }

    public void assertOwnedBy(Long userId) {
        if (!this.userId.equals(userId)) {
            throw MessageErrorCode.MESSAGE_FORBIDDEN.toDomainException();
        }
    }
}
