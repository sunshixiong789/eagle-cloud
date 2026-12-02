package com.eagle.system.realtime.infrastructure.websocket;

import org.jspecify.annotations.Nullable;

/**
 * 多实例 WebSocket 集群分发消息载荷。
 *
 * @author eagle
 */
public record WebSocketClusterMessage(
        Type type,
        @Nullable String userId,
        String destination,
        String payloadJson) {

    public enum Type {
        USER,
        BROADCAST
    }
}
