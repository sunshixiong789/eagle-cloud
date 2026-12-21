package com.eagle.amqp.support;

import com.eagle.amqp.listener.AbstractAmqpListener;
import com.eagle.amqp.listener.AbstractDlqListener;
import com.eagle.common.event.BaseEvent;
import com.eagle.common.tenant.TenantContext;
import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.common.tenant.TenantRuntime;
import org.jspecify.annotations.Nullable;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.ImmediateRequeueAmqpException;
import org.springframework.amqp.core.Message;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;

/**
 * 主队列解析失败由容器直接转入 DLQ；损坏死信只有在隔离提交后才能确认。
 * 业务异常由原重试策略处理。
 */
@Slf4j
public class AmqpMessageDispatcher {

    private final ObjectMapper objectMapper;
    private final DeadLetterQuarantine quarantine;

    public AmqpMessageDispatcher(ObjectMapper objectMapper) {
        this(objectMapper, new DeadLetterQuarantine((id, queue, bytes) -> {
            throw new IllegalStateException("no quarantine store");
        }, null, queue -> { throw new IllegalStateException("no listener registry"); }));
    }

    public AmqpMessageDispatcher(ObjectMapper objectMapper, DeadLetterQuarantine quarantine) {
        this.objectMapper = objectMapper;
        this.quarantine = quarantine;
    }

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
            if (event == null) {
                return;
            }
            dispatchEvent(listener, event, message);
            return;
        }

        TenantContext previous = TenantContextHolder.capture();
        try {
            // 先清空外层线程租户再反序列化，防止 BaseEvent() 构造器在缺省 tenantId 时误采集外层租户
            TenantContextHolder.clear();
            T event = deserialize(listener, message, rawBody);
            if (event == null) {
                return;
            }
            String tenantId;
            try {
                tenantId = AmqpTenantContextSupport.resolveTenantId(event, message);
            } catch (RuntimeException e) {
                // 租户解析失败时不可信任正文、事件 ID 或异常文本。最终 DLQ 没有下一跳。
                message.getMessageProperties().setContentType("application/octet-stream");
                if (listener instanceof AbstractDlqListener<?> dlq) {
                    quarantine.capture(dlq.resolveDlqName(), message.getBody());
                    return;
                }
                throw new AmqpRejectAndDontRequeueException("invalid tenant id");
            }
            if (tenantId != null) {
                TenantContextHolder.setTenantId(tenantId);
            }
            dispatchEvent(listener, event, message);
        } finally {
            TenantContextHolder.restore(previous);
        }
    }

    private <T extends BaseEvent> @Nullable T deserialize(AbstractAmqpListener<T> listener, Message message, String rawBody) {
        try {
            return java.util.Objects.requireNonNull(objectMapper.readValue(message.getBody(), listener.resolveEventClass()));
        } catch (Exception e) {
            // 防止框架在重投日志和异常头中输出文本消息或解析异常中的原文。
            message.getMessageProperties().setContentType("application/octet-stream");
            listener.notifyDeserializationFailed(message, rawBody, e);
            if (listener instanceof AbstractDlqListener<?> dlq) {
                quarantine.capture(dlq.resolveDlqName(), message.getBody());
                return null;
            }
            throw new AmqpRejectAndDontRequeueException("message deserialization failed");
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
