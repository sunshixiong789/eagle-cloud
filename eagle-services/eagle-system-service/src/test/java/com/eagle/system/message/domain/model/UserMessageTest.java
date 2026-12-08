package com.eagle.system.message.domain.model;

import com.eagle.common.exception.DomainException;
import com.eagle.system.message.domain.event.UserMessageCreatedEvent;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.AbstractAggregateRoot;
import org.springframework.test.util.ReflectionTestUtils;

import java.lang.reflect.Method;
import java.util.Collection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("UserMessage")
class UserMessageTest {

    @Test
    @DisplayName("@PostPersist 应注册携带 messageId 的 UserMessageCreatedEvent")
    void shouldRegisterCreatedEventOnPostPersist() throws Exception {
        UserMessage message = UserMessage.create(100L, MessageCategory.SYSTEM, "标题", "正文", "bk-1");
        ReflectionTestUtils.setField(message, "id", 42L);

        Method onPostPersist = UserMessage.class.getDeclaredMethod("onPostPersist");
        onPostPersist.setAccessible(true);
        onPostPersist.invoke(message);

        Method domainEventsMethod = AbstractAggregateRoot.class.getDeclaredMethod("domainEvents");
        domainEventsMethod.setAccessible(true);
        Collection<?> events = (Collection<?>) domainEventsMethod.invoke(message);

        assertThat(events).hasSize(1);
        assertThat(events.iterator().next()).isInstanceOfSatisfying(UserMessageCreatedEvent.class, event -> {
            assertThat(event.getMessageId()).isEqualTo(42L);
            assertThat(event.getUserId()).isEqualTo(100L);
            assertThat(event.getCategory()).isEqualTo(MessageCategory.SYSTEM);
            assertThat(event.getTitle()).isEqualTo("标题");
            assertThat(event.getContent()).isEqualTo("正文");
        });
    }

    @Test
    @DisplayName("markRead 与 assertOwnedBy 应维护已读状态和归属校验")
    void shouldMarkReadAndValidateOwnership() {
        UserMessage message = UserMessage.create(100L, MessageCategory.TRADE, "t", "c", null);

        assertThat(message.isRead()).isFalse();
        message.markRead();
        assertThat(message.isRead()).isTrue();

        message.assertOwnedBy(100L);
        assertThatThrownBy(() -> message.assertOwnedBy(200L))
                .isInstanceOf(DomainException.class);
    }
}
