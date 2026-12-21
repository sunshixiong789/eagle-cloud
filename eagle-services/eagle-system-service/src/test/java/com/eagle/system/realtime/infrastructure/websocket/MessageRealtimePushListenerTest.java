package com.eagle.system.realtime.infrastructure.websocket;

import com.eagle.common.metrics.BusinessMetrics;
import com.eagle.system.message.announcement.domain.event.AnnouncementPublishedEvent;
import com.eagle.system.message.announcement.domain.model.AnnouncementCategory;
import com.eagle.system.message.announcement.domain.model.TargetType;
import com.eagle.system.message.domain.event.UserMessageCreatedEvent;
import com.eagle.system.message.domain.model.MessageCategory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
@DisplayName("MessageRealtimePushListener")
class MessageRealtimePushListenerTest {

    @Mock
    private WebSocketSessionManager sessionManager;

    @Mock
    private BusinessMetrics metrics;

    @Test
    @DisplayName("提交和异步等待跨过到期点时禁止全员广播")
    void shouldSkipBroadcastWhenExpiredAfterCommit() {
        listener.onAnnouncementPublished(new AnnouncementPublishedEvent(2L, AnnouncementCategory.SYSTEM,
                TargetType.ALL, "标题", "正文", java.time.LocalDateTime.now().minusSeconds(1)));
        verifyNoInteractions(sessionManager);
    }

    @InjectMocks
    private MessageRealtimePushListener listener;

    @Test
    @DisplayName("站内消息创建后应向目标用户私信队列单播推送")
    void shouldPushUserMessageToUserQueue() {
        listener.onMessageCreated(new UserMessageCreatedEvent(
                10L, 100L, MessageCategory.SYSTEM, "系统通知", "欢迎使用"));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> payloadCaptor = ArgumentCaptor.forClass(Map.class);
        verify(sessionManager).sendToUser(
                eq("100"),
                eq(MessageRealtimePushListener.USER_MESSAGE_DESTINATION),
                payloadCaptor.capture());
        assertThat(payloadCaptor.getValue())
                .containsEntry("id", 10L)
                .containsEntry("category", "SYSTEM")
                .containsEntry("title", "系统通知")
                .containsEntry("content", "欢迎使用");
    }

    @Test
    @DisplayName("全员公告发布后应通过统一调度器广播至公共公告频道")
    void shouldBroadcastAllTargetAnnouncement() {
        listener.onAnnouncementPublished(new AnnouncementPublishedEvent(
                20L, AnnouncementCategory.MAINTENANCE, TargetType.ALL, "停机维护", "今晚 23 点"));

        var captor = ArgumentCaptor.forClass(MessageRealtimePushListener.AnnouncementBroadcastPayload.class);
        verify(sessionManager).broadcast(
                eq(MessageRealtimePushListener.ANNOUNCEMENT_DESTINATION),
                captor.capture());
        assertThat(captor.getValue())
                .isEqualTo(new MessageRealtimePushListener.AnnouncementBroadcastPayload(
                        20L, "MAINTENANCE", "停机维护", "今晚 23 点"));
    }

    @Test
    @DisplayName("非全员（ROLE/TAG）公告不应通过公共 WebSocket 频道广播")
    void shouldSkipNonAllAnnouncementBroadcast() {
        listener.onAnnouncementPublished(new AnnouncementPublishedEvent(
                21L, AnnouncementCategory.SYSTEM, TargetType.ROLE, "内部通知", "仅管理员可见"));
        listener.onAnnouncementPublished(new AnnouncementPublishedEvent(
                22L, AnnouncementCategory.ACTIVITY, TargetType.TAG, "VIP 通知", "仅 VIP 可见"));

        verifyNoInteractions(sessionManager);
    }

    @Test
    @DisplayName("推送异常应捕获并记录告警，不向外抛出")
    void shouldSwallowPushException() {
        doThrow(new RuntimeException("ws error"))
                .when(sessionManager).sendToUser(any(), any(), any());
        doThrow(new RuntimeException("ws error"))
                .when(sessionManager).broadcast(any(), any());

        assertThatCode(() -> {
            listener.onMessageCreated(new UserMessageCreatedEvent(
                    1L, 2L, MessageCategory.SYSTEM, "t", "c"));
            listener.onAnnouncementPublished(new AnnouncementPublishedEvent(
                    3L, AnnouncementCategory.SYSTEM, TargetType.ALL, "t", "c"));
        }).doesNotThrowAnyException();
        verify(metrics).increment("realtime.failures", "type", "message");
        verify(metrics).increment("realtime.failures", "type", "announcement");
    }
}
