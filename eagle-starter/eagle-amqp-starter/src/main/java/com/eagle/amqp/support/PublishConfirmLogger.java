package com.eagle.amqp.support;

import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

/**
 * 记录 broker 未确认（nack）的发布。
 *
 * <p><b>与 {@link UnroutableMessageLogger} 的分工</b>——两者是<b>不同</b>的失败模式，缺一不可：
 * <ul>
 *   <li>return（unroutable）：broker <b>收到了</b>，但没有队列匹配 routing key</li>
 *   <li>nack（本类）：broker <b>压根没收下</b> —— 磁盘写满、内存告警、队列所在节点不可用</li>
 * </ul>
 *
 * <p>回调记录 broker 的 nack 原因。发布器等待 confirm 并将失败抛给调用方。
 * 认证服务的 Outbox 处理器负责重试或 HTTP 兜底。
 *
 * @author eagle
 */
@Slf4j
public class PublishConfirmLogger implements RabbitTemplate.ConfirmCallback {

    @Override
    public void confirm(@Nullable CorrelationData correlationData, boolean ack, @Nullable String cause) {
        if (ack) {
            return;
        }
        log.error("[AMQP NACK] broker did NOT accept the message, it is LOST: eventId={}, cause={}. "
                        + "上游事务已提交但事件未送达，需要人工补偿 —— "
                        + "常见原因：broker 磁盘/内存告警、镜像队列节点不可用。",
                correlationData == null ? "unknown" : correlationData.getId(),
                cause);
    }
}
