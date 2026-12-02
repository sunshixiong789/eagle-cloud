package com.eagle.system.realtime.infrastructure.websocket;

import lombok.RequiredArgsConstructor;
import org.springframework.messaging.simp.SimpMessagingTemplate;

/**
 * 单机 WebSocket 消息分发器，直接通过本地 {@link SimpMessagingTemplate} 推送。
 *
 * @author eagle
 */
@RequiredArgsConstructor
public class LocalWebSocketMessageDispatcher implements WebSocketMessageDispatcher {

    private final SimpMessagingTemplate messagingTemplate;

    @Override
    public void dispatchToUser(String userId, String destination, Object payload) {
        messagingTemplate.convertAndSendToUser(userId, destination, payload);
    }

    @Override
    public void dispatchBroadcast(String destination, Object payload) {
        messagingTemplate.convertAndSend(destination, payload);
    }
}
