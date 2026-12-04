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

    @Test
    void routesChatBroadcastAndPrivateMessagesToExpectedDestinations() {
        WebSocketMessageDispatcher dispatcher = mock(WebSocketMessageDispatcher.class);
        SimpMessagingTemplate template = mock(SimpMessagingTemplate.class);
        WebSocketMetrics metrics = mock(WebSocketMetrics.class);
        WebSocketSessionManager manager = new WebSocketSessionManager(dispatcher, template, metrics);

        manager.broadcastPublic("hello");
        manager.sendPrivate("user-1", "secret");

        verify(dispatcher).dispatchBroadcast("/topic/public", "hello");
        verify(dispatcher).dispatchToUser("user-1", "/queue/private", "secret");
        verify(metrics, org.mockito.Mockito.times(2)).onMessageSent();
    }
}
