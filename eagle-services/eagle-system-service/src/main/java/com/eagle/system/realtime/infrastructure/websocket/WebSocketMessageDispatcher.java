package com.eagle.system.realtime.infrastructure.websocket;

/**
 * WebSocket 消息分发器抽象：屏蔽单机直发与多实例集群转发差异。
 *
 * @author eagle
 */
public interface WebSocketMessageDispatcher {

    /**
     * 向指定用户分发点对点消息。
     */
    void dispatchToUser(String userId, String destination, Object payload);

    /**
     * 向指定目标分发广播消息。
     */
    void dispatchBroadcast(String destination, Object payload);
}
