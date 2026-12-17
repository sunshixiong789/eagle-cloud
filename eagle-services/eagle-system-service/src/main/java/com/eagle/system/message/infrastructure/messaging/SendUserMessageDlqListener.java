package com.eagle.system.message.infrastructure.messaging;

import com.eagle.amqp.listener.AbstractDlqListener;
import com.eagle.amqp.properties.AmqpProperties;
import com.eagle.common.alert.AlertEvent;
import com.eagle.common.alert.AlertService;
import com.eagle.common.alert.AlertSeverity;
import com.eagle.system.message.application.event.SendUserMessageMessage;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Map;

/**
 * SendUserMessage DLQ 兜底——重试耗尽（{@code spring.rabbitmq.listener.simple.retry.max-retries}）仍失败时进入此处。
 *
 * <p>先在本模块持久化失败元数据，再发送告警。补发由原生产者沿用事件 ID 和业务键。
 *
 * @author sunshixiong
 */
@Slf4j
@Component
public class SendUserMessageDlqListener extends AbstractDlqListener<SendUserMessageMessage> {

    private static final String ALERT_SOURCE = "eagle-system-service";
    private static final String ALERT_CATEGORY = "mq-dlq";

    private final AlertService alertService;
    private final JdbcTemplate jdbc;

    public SendUserMessageDlqListener(AmqpProperties props, AlertService alertService, JdbcTemplate jdbc) {
        super(props);
        this.alertService = alertService;
        this.jdbc = jdbc;
    }

    /** 逻辑 topic 名，环境前缀由基类拼 —— 与 {@link SendUserMessageConsumer#getTopic()} 保持一致。 */
    @Override
    protected String getOriginalTopic() {
        return SendUserMessageConsumer.USER_MESSAGE_SEND_TOPIC;
    }

    @Override
    protected String getOriginalConsumerGroup() {
        return SendUserMessageConsumer.CONSUMER_GROUP;
    }

    @Override
    protected Class<SendUserMessageMessage> getEventClass() {
        return SendUserMessageMessage.class;
    }

    @Override
    protected void handleDeadLetter(SendUserMessageMessage event, int totalAttempts) {
        jdbc.update("""
                INSERT INTO user_message_failure (event_id, tenant_id, total_attempts) VALUES (?, ?, ?)
                ON CONFLICT (event_id, tenant_id) DO UPDATE
                SET total_attempts = greatest(user_message_failure.total_attempts, EXCLUDED.total_attempts)
                """, event.getEventId(), event.getTenantId(), totalAttempts);
        log.error("站内信投递失败 eventId={} attempts={}", event.getEventId(), totalAttempts);
        alertService.send(new AlertEvent(
                AlertSeverity.ERROR,
                ALERT_SOURCE,
                ALERT_CATEGORY,
                "SendUserMessage 死信投递",
                "站内信落库失败，用户可能收不到消息，需人工补发",
                Map.of(
                        "eventId", String.valueOf(event.getEventId()),
                        "totalAttempts", String.valueOf(totalAttempts)),
                null,
                Instant.now()));
    }
}
