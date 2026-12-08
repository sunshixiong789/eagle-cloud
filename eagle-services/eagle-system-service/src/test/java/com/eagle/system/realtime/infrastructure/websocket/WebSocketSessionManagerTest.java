package com.eagle.system.realtime.infrastructure.websocket;

import org.junit.jupiter.api.Test;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class WebSocketSessionManagerTest {

    @Test
    void routesBroadcastAndTargetedMessagesThroughClusterDispatcher() {
        WebSocketMessageDispatcher dispatcher = mock(WebSocketMessageDispatcher.class);
        WebSocketMetrics metrics = mock(WebSocketMetrics.class);
        WebSocketSessionManager manager = new WebSocketSessionManager(dispatcher, metrics);

        manager.broadcast("/topic/announcements", "announcement");
        manager.sendToUser("user-1", "/queue/messages", "notice");

        verify(dispatcher).dispatchBroadcast("/topic/announcements", "announcement");
        verify(dispatcher).dispatchToUser("user-1", "/queue/messages", "notice");
        verify(metrics, org.mockito.Mockito.times(2)).onMessageSent();
    }

    @Test
    void routesChatBroadcastAndPrivateMessagesToExpectedDestinations() {
        WebSocketMessageDispatcher dispatcher = mock(WebSocketMessageDispatcher.class);
        WebSocketMetrics metrics = mock(WebSocketMetrics.class);
        WebSocketSessionManager manager = new WebSocketSessionManager(dispatcher, metrics);

        manager.broadcastPublic("hello");
        manager.sendPrivate("user-1", "secret");

        verify(dispatcher).dispatchBroadcast("/topic/public", "hello");
        verify(dispatcher).dispatchToUser("user-1", "/queue/private", "secret");
        verify(metrics, org.mockito.Mockito.times(2)).onMessageSent();
    }
}
