package com.eagle.system.base.domain.port;

import org.jspecify.annotations.Nullable;

/**
 * 共享死信存储端口（Open Host Service）。
 *
 * <p>供消费 RabbitMQ 集成事件的各业务模块在重试耗尽进入死信队列时，
 * 持久化原始事件元数据与失败上下文以便排查和人工重放。</p>
 */
public interface DeadLetterStore {

    /**
     * 持久化死信消息记录（无租户上下文）。
     *
     * @param eventId       事件唯一标识，用于排查和幂等重放
     * @param topic         消息主题
     * @param tag           消息标签或路由键
     * @param consumerGroup 消费组名称
     * @param totalAttempts 累计消费尝试次数
     * @param payload       原始消息体文本
     * @param errorMessage  最终失败原因摘要
     */
    default void save(String eventId, String topic, String tag, String consumerGroup,
                      int totalAttempts, String payload, String errorMessage) {
        save(eventId, topic, tag, consumerGroup, totalAttempts, payload, errorMessage, null);
    }

    /**
     * 持久化死信消息记录并可选记录来源租户标识。
     *
     * @param eventId       事件唯一标识，用于排查和幂等重放
     * @param topic         消息主题
     * @param tag           消息标签或路由键
     * @param consumerGroup 消费组名称
     * @param totalAttempts 累计消费尝试次数
     * @param payload       原始消息体文本
     * @param errorMessage  最终失败原因摘要
     * @param tenantId      可选来源租户 ID（用于运维筛选）
     */
    void save(String eventId, String topic, String tag, String consumerGroup,
              int totalAttempts, String payload, String errorMessage, @Nullable String tenantId);
}
