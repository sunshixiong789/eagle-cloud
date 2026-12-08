package com.eagle.system.realtime.infrastructure.websocket;

import com.eagle.system.realtime.domain.port.ChatPushPort;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@RequiredArgsConstructor
class WebSocketSessionManager implements ChatPushPort {

    private static final String PUBLIC_CHAT_DESTINATION = "/topic/public";
    private static final String PRIVATE_CHAT_DESTINATION = "/queue/private";

    private final WebSocketMessageDispatcher dispatcher;
    private final WebSocketMetrics metrics;

    @Override
    public void sendPrivate(String userId, Object payload) {
        sendToUser(userId, PRIVATE_CHAT_DESTINATION, payload);
    }

    @Override
    public void broadcastPublic(Object payload) {
        broadcast(PUBLIC_CHAT_DESTINATION, payload);
    }

    void sendToUser(String userId, String destination, Object payload) {
        send(destination, () -> dispatcher.dispatchToUser(userId, destination, payload));
    }

    void broadcast(String destination, Object payload) {
        send(destination, () -> dispatcher.dispatchBroadcast(destination, payload));
    }

    private void send(String destination, Runnable delivery) {
        try {
            delivery.run();
            metrics.onMessageSent();
        } catch (RuntimeException ex) {
            log.warn("[WebSocket] Failed to send message to {}", destination, ex);
        }
    }
}
