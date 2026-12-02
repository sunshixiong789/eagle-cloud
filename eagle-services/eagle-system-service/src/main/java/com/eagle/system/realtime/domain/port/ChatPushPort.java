package com.eagle.system.realtime.domain.port;

/**
 * 实时聊天消息推送端口（Driven Port）。
 *
 * <p>底层推送异常由基础设施实现记录告警日志降级处理，不向聊天应用服务抛出。</p>
 */
public interface ChatPushPort {

    /**
     * 向指定用户发送点对点实时聊天消息（支持跨实例会话路由）。
     *
     * @param userId      目标用户 ID 字符串
     * @param destination STOMP 订阅目的地
     * @param payload     消息载荷
     */
    void sendToUser(String userId, String destination, Object payload);

    /**
     * 向指定目的地的全部在线订阅者广播实时聊天消息（跨实例分发）。
     *
     * @param destination STOMP 广播目的地
     * @param payload     消息载荷
     */
    void broadcast(String destination, Object payload);
}
