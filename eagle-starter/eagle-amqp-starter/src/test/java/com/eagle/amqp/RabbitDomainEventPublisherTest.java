package com.eagle.amqp;

import com.eagle.amqp.exception.AmqpErrorCode;
import com.eagle.amqp.properties.AmqpProperties;
import com.eagle.amqp.publisher.RabbitDomainEventPublisher;
import com.eagle.common.event.BaseEvent;
import com.eagle.common.exception.ServiceException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.core.ReturnedMessage;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.connection.Connection;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.connection.ConnectionListener;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
@DisplayName("发布等待 broker confirm")
class RabbitDomainEventPublisherTest {

    @Mock
    private RabbitTemplate rabbitTemplate;
    @Mock
    private RabbitAdmin rabbitAdmin;
    @Mock
    private ConnectionFactory connectionFactory;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private AmqpProperties properties;
    private RabbitDomainEventPublisher publisher;

    @BeforeEach
    void setUp() {
        properties = new AmqpProperties();
        publisher = new RabbitDomainEventPublisher(
                rabbitTemplate, rabbitAdmin, connectionFactory, properties, objectMapper);
    }

    @Test
    @DisplayName("收到确认时完成发送，消息保留事件 ID、JSON 格式和持久化标记")
    void shouldSendPersistentJsonWithEventIdentityWhenBrokerAcks() {
        properties.setExchangePrefix("dev_");
        var event = new SampleEvent();
        event.setEventId("event-42");
        completeConfirm(true, false);

        publisher.publish("demo", "sample.created", event);

        var exchange = ArgumentCaptor.forClass(TopicExchange.class);
        var message = ArgumentCaptor.forClass(Message.class);
        var correlation = ArgumentCaptor.forClass(CorrelationData.class);
        var publication = inOrder(rabbitAdmin, rabbitTemplate);
        publication.verify(rabbitAdmin).declareExchange(exchange.capture());
        publication.verify(rabbitTemplate).send(eq("dev_demo"), eq("sample.created"),
                message.capture(), correlation.capture());
        assertThat(exchange.getValue().getName()).isEqualTo("dev_demo");
        assertThat(exchange.getValue().isDurable()).isTrue();
        assertThat(correlation.getValue().getId()).isEqualTo("event-42");
        MessageProperties metadata = message.getValue().getMessageProperties();
        assertThat(metadata.getContentType()).isEqualTo(MessageProperties.CONTENT_TYPE_JSON);
        assertThat(metadata.getContentEncoding()).isEqualTo("UTF-8");
        assertThat(metadata.getMessageId()).isEqualTo("event-42");
        assertThat(metadata.getCorrelationId()).isEqualTo("event-42");
        assertThat(metadata.getDeliveryMode()).isEqualTo(MessageDeliveryMode.PERSISTENT);
        assertThat(metadata.getHeaders()).doesNotContainKey("__TypeId__");
        assertThat(objectMapper.readTree(message.getValue().getBody()).get("eventId").asString())
                .isEqualTo("event-42");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = " \t")
    @DisplayName("路由键为空或仅有空白时使用缺省路由键")
    void shouldUseDefaultRoutingKeyWhenKeyIsEmpty(String routingKey) {
        completeConfirm(true, false);

        publisher.publish("demo", routingKey, new SampleEvent());

        verify(rabbitTemplate).send(eq("demo"), eq("#"), any(Message.class), any(CorrelationData.class));
    }

    @Test
    @DisplayName("连接内重复发布只声明一次交换机，重连后的首次发送重新声明")
    void shouldRedeclareExchangeWhenConnectionIsRecreated() {
        completeConfirm(true, false);
        var callbacks = ArgumentCaptor.forClass(ConnectionListener.class);
        verify(connectionFactory).addConnectionListener(callbacks.capture());
        var event = new SampleEvent();

        publisher.publish("demo", event);
        publisher.publish("demo", event);

        var exchange = ArgumentCaptor.forClass(TopicExchange.class);
        verify(rabbitAdmin).declareExchange(exchange.capture());
        assertThat(exchange.getValue().getName()).isEqualTo("demo");

        callbacks.getValue().onCreate(mock(Connection.class));
        publisher.publish("demo", event);

        verify(rabbitAdmin, times(2)).declareExchange(any(TopicExchange.class));
        verify(rabbitTemplate, times(3))
                .send(eq("demo"), eq("#"), any(Message.class), any(CorrelationData.class));
    }

    @Test
    @DisplayName("broker nack 时抛 PUBLISH_FAILED")
    void shouldFailWhenBrokerNacks() {
        completeConfirm(false, false);

        var error = catchThrowableOfType(ServiceException.class, () -> publisher.publish("demo", new SampleEvent()));

        assertThat(error.getErrorCode()).isEqualTo(AmqpErrorCode.PUBLISH_FAILED);
    }

    @Test
    @DisplayName("不可路由时抛 PUBLISH_FAILED")
    void shouldFailWhenUnroutable() {
        completeConfirm(true, true);

        var error = catchThrowableOfType(ServiceException.class, () -> publisher.publish("demo", new SampleEvent()));

        assertThat(error.getErrorCode()).isEqualTo(AmqpErrorCode.PUBLISH_FAILED);
    }

    @Test
    @DisplayName("消息已发出但确认超时时向调用方报告失败")
    void shouldReportFailureWithoutResendingWhenConfirmTimesOut() {
        properties.setPublisherConfirmTimeout(Duration.ZERO);

        assertThatThrownBy(() -> publisher.publish("demo", new SampleEvent()))
                .isInstanceOfSatisfying(ServiceException.class, error -> {
                    assertThat(error.getErrorCode()).isEqualTo(AmqpErrorCode.PUBLISH_FAILED);
                    assertThat(error.getCause()).isInstanceOf(TimeoutException.class);
                });
        verify(rabbitTemplate).send(anyString(), anyString(), any(Message.class), any(CorrelationData.class));
    }

    @Test
    @DisplayName("序列化失败时保留原异常且不发送半成品")
    void shouldSkipSendWhenSerializationFails() {
        assertThatThrownBy(() -> publisher.publish("demo", new UnserializableEvent()))
                .isInstanceOfSatisfying(ServiceException.class, error -> {
                    assertThat(error.getErrorCode()).isEqualTo(AmqpErrorCode.PUBLISH_FAILED);
                    assertThat(error.getCause()).isInstanceOf(JacksonException.class)
                            .hasRootCauseMessage("event property unavailable");
                });
        verifyNoInteractions(rabbitTemplate);
    }

    @Test
    @DisplayName("RabbitTemplate 发送异常时转换为 PUBLISH_FAILED 并保留原异常")
    void shouldPreserveTransportFailureWhenSendThrows() {
        var failure = new AmqpException("channel closed");
        doThrow(failure).when(rabbitTemplate)
                .send(anyString(), anyString(), any(Message.class), any(CorrelationData.class));

        assertThatThrownBy(() -> publisher.publish("demo", new SampleEvent()))
                .isInstanceOfSatisfying(ServiceException.class, error -> {
                    assertThat(error.getErrorCode()).isEqualTo(AmqpErrorCode.PUBLISH_FAILED);
                    assertThat(error.getCause()).isSameAs(failure);
                });
    }

    @Test
    @DisplayName("异步确认异常完成时报告失败并透传实际原因")
    void shouldExposeCauseWhenConfirmCompletesExceptionally() {
        var failure = new IllegalStateException("broker connection lost during confirm");
        doAnswer(invocation -> {
            CorrelationData correlation = invocation.getArgument(3);
            correlation.getFuture().completeExceptionally(failure);
            return null;
        }).when(rabbitTemplate).send(anyString(), anyString(), any(Message.class), any(CorrelationData.class));

        assertThatThrownBy(() -> publisher.publish("demo", new SampleEvent()))
                .isInstanceOfSatisfying(ServiceException.class, error -> {
                    assertThat(error.getErrorCode()).isEqualTo(AmqpErrorCode.PUBLISH_FAILED);
                    assertThat(error.getCause()).isSameAs(failure);
                });
    }

    @Test
    @DisplayName("等待确认时被中断，报告发布失败并保留中断状态")
    void shouldRestoreInterruptFlagWhenWaitingForConfirmIsInterrupted() {
        doAnswer(invocation -> {
            Thread.currentThread().interrupt();
            return null;
        }).when(rabbitTemplate).send(anyString(), anyString(), any(Message.class), any(CorrelationData.class));

        try {
            assertThatThrownBy(() -> publisher.publish("demo", new SampleEvent()))
                    .isInstanceOfSatisfying(ServiceException.class, error -> {
                        assertThat(error.getErrorCode()).isEqualTo(AmqpErrorCode.PUBLISH_FAILED);
                        assertThat(error.getCause()).isInstanceOf(InterruptedException.class);
                    });
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
    }

    private void completeConfirm(boolean ack, boolean returned) {
        doAnswer(invocation -> {
            CorrelationData correlation = invocation.getArgument(3);
            if (returned) {
                Message message = invocation.getArgument(2);
                correlation.setReturned(new ReturnedMessage(message, 312, "NO_ROUTE", "ex", "rk"));
            }
            correlation.getFuture().complete(new CorrelationData.Confirm(ack, ack ? null : "disk full"));
            return null;
        }).when(rabbitTemplate).send(anyString(), anyString(), any(Message.class), any(CorrelationData.class));
    }

    static class SampleEvent extends BaseEvent {
    }

    static class UnserializableEvent extends SampleEvent {
        public String getUnavailableProperty() {
            throw new IllegalStateException("event property unavailable");
        }
    }
}
