package com.eagle.system.realtime.infrastructure.websocket;

import com.eagle.system.message.domain.port.RealtimePushPort;
import com.eagle.system.realtime.domain.port.ChatPushPort;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.messaging.simp.SimpMessagingTemplate;

@Slf4j
@RequiredArgsConstructor
class WebSocketSessionManager implements ChatPushPort, RealtimePushPort {

    private final WebSocketMessageDispatcher dispatcher;
    private final SimpMessagingTemplate localMessagingTemplate;
    private final WebSocketMetrics metrics;

    @Override
    public void sendToUser(String userId, String destination, Object payload) {
        send(destination, () -> dispatcher.dispatchToUser(userId, destination, payload));
    }

    @Override
    public void broadcast(String destination, Object payload) {
        send(destination, () -> dispatcher.dispatchBroadcast(destination, payload));
    }

    @Override
    public void broadcastLocally(String destination, Object payload) {
        // 公告已经通过 Redis 通知各实例，每个实例只投递本地会话。
        send(destination, () -> localMessagingTemplate.convertAndSend(destination, payload));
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
