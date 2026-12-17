package com.eagle.auth.core.infrastructure.event;

import com.eagle.amqp.publisher.DomainEventPublisher;
import com.eagle.common.metrics.BusinessMetrics;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

/**
 * auth-service 登录日志集成事件异步发布器。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AuthLoginLogPublisher {

    public static final String TOPIC = "eagle_auth_events";
    public static final String TAG = "auth.login";

    private final DomainEventPublisher publisher;
    private final BusinessMetrics metrics;

    /**
     * 异步发布登录日志事件，避免 RabbitMQ 抖动阻塞认证主链路。
     *
     * @param event 已在请求线程内补齐上下文信息的登录日志事件
     */
    @Async("taskExecutor")
    public void publish(LoginLogIntegrationEvent event) {
        try {
            publisher.publish(TOPIC, TAG, event);
        } catch (RuntimeException ex) {
            metrics.increment("login.log.failures", "stage", "publish");
            log.warn("登录日志未投递 eventId={} 原因={}", event.getEventId(), ex.getClass().getSimpleName());
        }
    }
}
