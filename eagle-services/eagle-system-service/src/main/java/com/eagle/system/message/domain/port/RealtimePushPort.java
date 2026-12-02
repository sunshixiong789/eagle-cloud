package com.eagle.system.message.domain.port;

/**
 * 站内消息与公告实时推送端口（Driven Port）。
 *
 * <p>底层 WebSocket 推送失败由实现记录告警日志降级处理，不中断站内消息或公告业务主流程。</p>
 */
public interface RealtimePushPort {

    /**
     * 向指定用户推送实时消息（经集群分发路由至会话所在实例）。
     *
     * @param userId      目标用户 ID 字符串
     * @param destination STOMP 订阅目的地
     * @param payload     推送消息载荷
     */
    void sendToUser(String userId, String destination, Object payload);

    /**
     * 仅向当前服务实例的本地订阅会话广播消息。
     *
     * <p>用于跨实例广播通道已将消息投递到各节点后的本地会话下发，避免重复跨节点转发。</p>
     *
     * @param destination STOMP 广播目的地
     * @param payload     推送消息载荷
     */
    void broadcastLocally(String destination, Object payload);
}
