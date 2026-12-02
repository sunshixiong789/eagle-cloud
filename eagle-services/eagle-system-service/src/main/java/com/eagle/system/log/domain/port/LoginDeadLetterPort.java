package com.eagle.system.log.domain.port;

/**
 * 日志域登录事件死信落库端口（Driven Port）。
 *
 * <p>当登录审计相关 MQ 消息消费达到最大重试次数仍失败时，由基础设施适配器持久化到死信表供排查与重放。</p>
 */
public interface LoginDeadLetterPort {

    /**
     * 持久化登录事件消费失败的死信记录。
     *
     * @param eventId       事件唯一标识，用于排查和幂等重放
     * @param topic         消息主题
     * @param tag           消息标签或路由键
     * @param consumerGroup 消费组名称
     * @param totalAttempts 累计消费尝试次数
     * @param payload       原始消息体文本
     * @param errorMessage  最终失败原因摘要
     */
    void save(String eventId, String topic, String tag, String consumerGroup,
              int totalAttempts, String payload, String errorMessage);
}
