package com.eagle.amqp.publisher;

import com.eagle.amqp.exception.AmqpErrorCode;
import com.eagle.amqp.listener.AbstractAmqpListener;
import com.eagle.amqp.listener.AbstractDlqListener;
import com.eagle.amqp.properties.AmqpProperties;
import com.eagle.amqp.support.AmqpMessageDispatcher;
import com.eagle.amqp.support.AmqpTenantContextSupport;
import com.eagle.amqp.support.AmqpTopicMatcher;
import com.eagle.amqp.support.ExchangeNaming;
import com.eagle.common.event.BaseEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.beans.factory.ObjectProvider;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.util.List;

/**
 * {@link DomainEventPublisher} 的进程内内存实现（单体聚合模式使用）。
 *
 * <p>保留与 {@link RabbitDomainEventPublisher} 相同的 JSON 契约序列化、exchange 前缀拼装与
 * AMQP topic routing key 匹配语义，使生产方（{@code XxxIntegrationEvent}）与消费方
 * （{@code XxxMessage}）在不依赖 RabbitMQ 的前提下仍保持跨模块 DTO 解耦。
 *
 * <p>若任一匹配的主消费者处理失败，将记录错误日志并在其余独立消费者执行完成后重抛首个异常，
 * 以便上游 {@code @OutboxHandler} 感知失败并保留 Outbox 记录重试。
 *
 * @author eagle
 */
@Slf4j
@RequiredArgsConstructor
public class InMemoryDomainEventPublisher implements DomainEventPublisher {

    private final ObjectProvider<AbstractAmqpListener<?>> listeners;
    private final AmqpProperties properties;
    private final ObjectMapper objectMapper;
    private final AmqpMessageDispatcher dispatcher;

    @Override
    public <T extends BaseEvent> void publish(String topic, T event) {
        publish(topic, ExchangeNaming.MATCH_ALL_ROUTING_KEY, event);
    }

    @Override
    public <T extends BaseEvent> void publish(String topic, String routingKey, T event) {
        String exchange = ExchangeNaming.exchange(properties.getExchangePrefix(), topic);
        String key = (routingKey == null || routingKey.isBlank())
                ? ExchangeNaming.MATCH_ALL_ROUTING_KEY
                : routingKey;

        byte[] body;
        try {
            body = objectMapper.writeValueAsBytes(event);
        } catch (JacksonException e) {
            log.error("[IN-MEMORY AMQP] serialize failed: exchange={}, routingKey={}, eventId={}",
                    exchange, key, event.getEventId(), e);
            throw AmqpErrorCode.PUBLISH_FAILED.toServiceException(e);
        }

        MessageProperties messageProperties = AmqpTenantContextSupport.createJsonMessageProperties(event);
        Message message = MessageBuilder.withBody(body).andProperties(messageProperties).build();

        List<AbstractAmqpListener<?>> targets = listeners.stream()
                .filter(listener -> !(listener instanceof AbstractDlqListener<?>))
                .filter(listener -> exchange.equals(listener.resolveExchangeName()))
                .filter(listener -> AmqpTopicMatcher.matches(listener.resolveRoutingKey(), key))
                .toList();

        if (targets.isEmpty()) {
            if (event instanceof RequiresSubscriber) {
                log.error("[IN-MEMORY AMQP] missing required subscriber: exchange={}, routingKey={}, eventId={}",
                        exchange, key, event.getEventId());
                throw AmqpErrorCode.PUBLISH_FAILED.toServiceException();
            }
            log.debug("[IN-MEMORY AMQP] no matching listener: exchange={}, routingKey={}, eventId={}",
                    exchange, key, event.getEventId());
            return;
        }

        RuntimeException firstFailure = null;
        for (AbstractAmqpListener<?> target : targets) {
            try {
                dispatcher.dispatch(target, message);
                log.debug("[IN-MEMORY AMQP] dispatched: exchange={}, routingKey={}, listener={}, eventId={}",
                        exchange, key, target.getClass().getSimpleName(), event.getEventId());
            } catch (RuntimeException ex) {
                log.error("[IN-MEMORY AMQP] listener failed: exchange={}, routingKey={}, listener={}, eventId={}",
                        exchange, key, target.getClass().getSimpleName(), event.getEventId(), ex);
                if (firstFailure == null) {
                    firstFailure = ex;
                }
            }
        }

        if (firstFailure != null) {
            throw firstFailure;
        }
    }
}
