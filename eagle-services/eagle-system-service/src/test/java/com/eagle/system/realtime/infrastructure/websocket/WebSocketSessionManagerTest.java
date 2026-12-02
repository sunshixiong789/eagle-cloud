package com.eagle.system.realtime.infrastructure.websocket;

import org.junit.jupiter.api.Test;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class WebSocketSessionManagerTest {

    @Test
    void sendsAnnouncementsFromRedisOnlyToLocalSessions() {
        WebSocketMessageDispatcher dispatcher = mock(WebSocketMessageDispatcher.class);
        SimpMessagingTemplate template = mock(SimpMessagingTemplate.class);
        WebSocketMetrics metrics = mock(WebSocketMetrics.class);
        WebSocketSessionManager manager = new WebSocketSessionManager(dispatcher, template, metrics);

        manager.broadcastLocally("/topic/announcements", "announcement");

        verify(template).convertAndSend("/topic/announcements", "announcement");
        verify(metrics).onMessageSent();
        verifyNoInteractions(dispatcher);
    }
}
