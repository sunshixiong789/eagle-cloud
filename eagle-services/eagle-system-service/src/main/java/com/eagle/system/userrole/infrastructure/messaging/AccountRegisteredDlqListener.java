package com.eagle.system.userrole.infrastructure.messaging;

import com.eagle.common.alert.AlertEvent;
import com.eagle.common.alert.AlertService;
import com.eagle.common.alert.AlertSeverity;
import com.eagle.amqp.listener.AbstractDlqListener;
import com.eagle.amqp.properties.AmqpProperties;
import com.eagle.system.userrole.domain.port.AccountDeadLetterPort;
import com.eagle.system.userrole.application.event.AccountRegisteredMessage;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.Map;

/**
 * AccountRegistered DLQ 兜底 —— 重试耗尽（{@code spring.rabbitmq.listener.simple.retry.max-retries}）仍失败时进入此处。
 * <p>
 * 业务影响:auth-service 已创建 Account,但 用户与角色模块 User 创建失败 — 数据不一致,
 * 后续登录时 {@code RemoteAuthorizationAdapter} 会查不到 user(返回 empty),
 * JWT claim 没有 name / roleCodes,权限失效。
 * <p>
 * 双层兜底: {@link AlertService} 写结构化 ERROR + MDC 标签,运维 Logback WebhookAppender
 * 按 {@code alert.category=mq-dlq} 转钉钉/企微; 本类同时保留传统 log.error 留底文件。
 */
@Slf4j
@Component
public class AccountRegisteredDlqListener extends AbstractDlqListener<AccountRegisteredMessage> {

    private static final String ALERT_SOURCE = "eagle-system-service";
    private static final String ALERT_CATEGORY = "mq-dlq";

    private final AlertService alertService;
    private final AccountDeadLetterPort deadLetters;
    private final ObjectMapper objectMapper;

    public AccountRegisteredDlqListener(AmqpProperties props,
                                        AlertService alertService,
                                        AccountDeadLetterPort deadLetters,
                                        ObjectMapper objectMapper) {
        super(props);
        this.alertService = alertService;
        this.deadLetters = deadLetters;
        this.objectMapper = objectMapper;
    }

    @Override
    protected String getOriginalTopic() {
        return AccountRegisteredConsumer.TOPIC;
    }

    @Override
    protected String getOriginalConsumerGroup() {
        return AccountRegisteredConsumer.CONSUMER_GROUP;
    }

    @Override
    protected Class<AccountRegisteredMessage> getEventClass() {
        return AccountRegisteredMessage.class;
    }

    @Override
    protected void handleDeadLetter(AccountRegisteredMessage event, int totalAttempts) {
        log.error("[DLQ ALERT] account-registered dead-letter: eventId={}, accountId={}, username={}, attempts={}",
                event.getEventId(), event.getAccountId(), event.getUsername(), totalAttempts);
        RuntimeException persistFailure = null;
        try {
            // 1) 落库 — 即使告警链路失败也留下原始证据
            persistDeadLetter(event, totalAttempts);
        } catch (RuntimeException ex) {
            persistFailure = ex;
        }
        try {
            // 2) 告警 — 落库失败或 webhook 异常都不阻断彼此
            alertService.send(new AlertEvent(
                    AlertSeverity.ERROR,
                    ALERT_SOURCE,
                    ALERT_CATEGORY,
                    "AccountRegistered 死信投递",
                    "用户与角色模块 User 创建失败,可能导致登录鉴权降级,需人工补录",
                    Map.of(
                            "eventId", String.valueOf(event.getEventId()),
                            "accountId", String.valueOf(event.getAccountId()),
                            "username", String.valueOf(event.getUsername()),
                            "totalAttempts", String.valueOf(totalAttempts)),
                    null,
                    Instant.now()));
        } catch (RuntimeException alertEx) {
            if (persistFailure != null) {
                persistFailure.addSuppressed(alertEx);
            } else {
                throw alertEx;
            }
        }
        if (persistFailure != null) {
            throw persistFailure;
        }
    }

    private void persistDeadLetter(AccountRegisteredMessage event, int totalAttempts) {
        try {
            String payload = objectMapper.writeValueAsString(event);
            deadLetters.save(
                    event.getEventId(),
                    AccountRegisteredConsumer.TOPIC,
                    AccountRegisteredConsumer.TAG,
                    AccountRegisteredConsumer.CONSUMER_GROUP,
                    totalAttempts,
                    payload,
                    "用户与角色模块 User 创建失败 - 详见 MDC traceId 关联的业务异常");
        } catch (RuntimeException ex) {
            log.error("persist dead letter failed, eventId={}", event.getEventId(), ex);
            throw ex;
        }
    }
}
