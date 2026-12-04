package com.eagle.system.realtime.domain.port;

/**
 * 实时聊天消息推送端口（Driven Port）。
 *
 * <p>屏蔽底层 WebSocket / STOMP 目的地与集群路由实现细节；底层推送异常由基础设施实现记录告警日志降级处理，不向控制层抛出。</p>
 */
public interface ChatPushPort {

    /**
     * 向指定用户发送私聊消息（支持跨实例会话路由）。
     *
     * @param userId  目标用户 ID 字符串
     * @param payload 消息载荷
     */
    void sendPrivate(String userId, Object payload);

    /**
     * 向全员公共聊天频道广播实时消息（跨实例分发）。
     *
     * @param payload 消息载荷
     */
    void broadcastPublic(Object payload);
}
