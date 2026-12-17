package com.eagle.amqp.support;

import com.eagle.amqp.listener.AbstractAmqpListener;
import com.eagle.amqp.listener.AbstractDlqListener;
import com.eagle.common.event.BaseEvent;
import com.eagle.common.tenant.TenantContext;
import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.common.tenant.TenantRuntime;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.ImmediateRequeueAmqpException;
import org.springframework.amqp.core.Message;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;

/**
 * 消息分发器：反序列化 → 交给业务 {@code handle()}。
 *
 * <p><b>重试与 DLQ 投递不在这里</b> —— 由容器上的 retry advice 完成。该 advice 由 Boot 的
 * {@code SimpleRabbitListenerContainerFactoryConfigurer} 按 {@code spring.rabbitmq.listener.simple.retry.*}
 * 装配（默认值见 {@code EagleAmqpDefaultsEnvironmentPostProcessor}），耗尽后交给
 * {@code EagleRepublishRecoverer} 投 DLX。本类只做两件事：
 *
 * <ol>
 *   <li><b>反序列化</b>：失败时抛 {@link AmqpRejectAndDontRequeueException}，最终由 recoverer
 *       投 DLQ 留证（报文本身有问题，重试多少次都一样）。
 *       跳过重试由 {@code EagleAmqpRetry} 经 Boot 的
 *       {@code RabbitListenerRetrySettingsCustomizer} 穿透 cause 链完成。</p></li>
 *   <li><b>DLQ 分支</b>：死信交给 {@code AbstractDlqListener}，失败只记日志 ——
 *       死信再投递会在 DLQ 里打转。</li>
 * </ol>
 *
 * <p>业务异常一律直接上抛，交给重试策略。
 *
 * <p>迁移期这里曾手写 {@code handleWithRetry()} 退避循环与 {@code sendToDeadLetter()}
 * 死信搬运，理由是"RabbitMQ 没有 Broker 侧重试"。实际上 Spring AMQP 的
 * {@code RetryInterceptorBuilder} + {@code RepublishMessageRecoverer} 早已提供，
 * 且在 spring-rabbit 4.1 已改用 Spring Framework 7 内置的 {@code core.retry}，
 * 连额外依赖都不需要。两段手写实现已删除。
 *
 * @author eagle
 */
@Slf4j
@RequiredArgsConstructor
public class AmqpMessageDispatcher {

    private final ObjectMapper objectMapper;

    /**
     * 处理一条消息。
     *
     * @param listener 目标消费者
     * @param message  原始 AMQP 消息
     * @param <T>      载荷类型
     */
    public <T extends BaseEvent> void dispatch(AbstractAmqpListener<T> listener, Message message) {
        String rawBody = new String(message.getBody(), StandardCharsets.UTF_8);

        if (!TenantRuntime.isEnabled()) {
            T event = deserialize(listener, message, rawBody);
            dispatchEvent(listener, event, message);
            return;
        }

        TenantContext previous = TenantContextHolder.capture();
        try {
            // 先清空外层线程租户再反序列化，防止 BaseEvent() 构造器在缺省 tenantId 时误采集外层租户
            TenantContextHolder.clear();
            T event = deserialize(listener, message, rawBody);
            String tenantId;
            try {
                tenantId = AmqpTenantContextSupport.resolveTenantId(event, message);
            } catch (RuntimeException e) {
                log.warn("[AMQP] invalid tenant id rejected: eventId={}", event.getEventId(), e);
                throw new AmqpRejectAndDontRequeueException("invalid tenant id", e);
            }
            if (tenantId != null) {
                TenantContextHolder.setTenantId(tenantId);
            }
            dispatchEvent(listener, event, message);
        } finally {
            TenantContextHolder.restore(previous);
        }
    }

    private <T extends BaseEvent> T deserialize(AbstractAmqpListener<T> listener, Message message, String rawBody) {
        try {
            return objectMapper.readValue(rawBody, listener.resolveEventClass());
        } catch (Exception e) {
            listener.notifyDeserializationFailed(message, rawBody, e);
            if (listener instanceof AbstractDlqListener<?>) {
                // DLQ 上再走 recoverer 会投到 {dlx}.dlx，等于丢掉证据；回队留给人工/下次处理
                throw new ImmediateRequeueAmqpException("dead letter deserialization failed", e);
            }
            throw new AmqpRejectAndDontRequeueException("message deserialization failed", e);
        }
    }

    private <T extends BaseEvent> void dispatchEvent(AbstractAmqpListener<T> listener, T event, Message message) {
        var previous = MDC.getCopyOfContextMap();
        try {
            MDC.put("event.id", event.getEventId());
            deliver(listener, event, message);
            log.info("事件处理成功，消费者={}", listener.getClass().getSimpleName());
        } catch (RuntimeException ex) {
            log.warn("事件处理失败，消费者={} 原因={}", listener.getClass().getSimpleName(), ex.getClass().getSimpleName());
            throw ex;
        } finally {
            if (previous == null) {
                MDC.clear();
            } else {
                MDC.setContextMap(previous);
            }
        }
    }

    private <T extends BaseEvent> void deliver(AbstractAmqpListener<T> listener, T event, Message message) {
        if (listener instanceof AbstractDlqListener<T> dlqListener) {
            try {
                dlqListener.dispatchDeadLetter(event, message);
            } catch (Exception e) {
                log.error("[AMQP] dead letter handling failed: queue={}, eventId={}",
                        dlqListener.resolveDlqName(), event.getEventId(), e);
                throw new ImmediateRequeueAmqpException("dead letter handling failed", e);
            }
            return;
        }

        // 业务异常直接上抛：重试与 DLQ 投递由容器的 retry advice 接管
        // （EagleAmqpAutoConfiguration#eagleAmqpListenerContainerFactory）
        listener.dispatch(event);
    }

}
