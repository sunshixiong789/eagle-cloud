package com.eagle.system.realtime.infrastructure.websocket;

import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.web.socket.messaging.SessionConnectedEvent;
import org.springframework.web.socket.messaging.SessionDisconnectEvent;

@Slf4j
class WebSocketEventListener {

    private final WebSocketMetrics webSocketMetrics;

    public WebSocketEventListener(WebSocketMetrics webSocketMetrics) {
        this.webSocketMetrics = webSocketMetrics;
    }

    /**
     * 处理 STOMP 连接建立事件。
     */
    @EventListener
    public void onSessionConnected(SessionConnectedEvent event) {
        StompHeaderAccessor accessor = StompHeaderAccessor.wrap(event.getMessage());
        log.debug("[WebSocket] 连接建立: sessionId={}", accessor.getSessionId());
        webSocketMetrics.onConnect();
    }

    /**
     * 处理 STOMP 连接断开事件。
     */
    @EventListener
    public void onSessionDisconnected(SessionDisconnectEvent event) {
        StompHeaderAccessor accessor = StompHeaderAccessor.wrap(event.getMessage());
        log.debug("[WebSocket] 连接断开: sessionId={}, reason={}",
                accessor.getSessionId(), event.getCloseStatus());
        webSocketMetrics.onDisconnect();
    }
}
