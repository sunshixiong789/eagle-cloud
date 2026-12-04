package com.eagle.amqp.support;

import com.eagle.amqp.listener.AbstractDlqListener;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.ImmediateRequeueAmqpException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.AmqpNackReceivedException;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.context.ConfigurableApplicationContext;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("AMQP 死信重投")
class EagleRepublishRecovererTest {

    @Mock
    RabbitTemplate template;
    @Mock
    ConfigurableApplicationContext context;

    @Test
    @DisplayName("重试耗尽时按原交换机和队列路由，并记录首次投递和重试次数")
    void shouldSendToMatchingDeadLetterExchangeWhenRetriesAreExhausted() {
        Message message = message();
        respondToPublish(message, true);

        recoverer().recover(message, new IllegalStateException("processing failed"));

        verify(template).send(eq("events.dlx"), eq("events.processor"), same(message), any(CorrelationData.class));
        assertThat(message.getMessageProperties().getHeaders())
                .containsEntry(AbstractDlqListener.ATTEMPTS_HEADER, 4);
    }

    @Test
    @DisplayName("坏报文跳过重试，死信只记录一次尝试")
    void shouldRecordSingleAttemptWhenMalformedMessageBypassesRetry() {
        Message message = message();
        respondToPublish(message, true);
        var rejected = new AmqpRejectAndDontRequeueException("invalid payload");

        recoverer().recover(message, new IllegalStateException("listener failed", rejected));

        assertThat(message.getMessageProperties().getHeaders())
                .containsEntry(AbstractDlqListener.ATTEMPTS_HEADER, 1);
    }

    @Test
    @DisplayName("Broker 拒绝死信投递时向容器传播否定确认")
    void shouldReportFailureWhenBrokerNacksDeadLetter() {
        Message message = message();
        respondToPublish(message, false);

        assertThatThrownBy(() -> recoverer().recover(message, new IllegalStateException("processing failed")))
                .isInstanceOf(AmqpNackReceivedException.class);
    }

    @Test
    @DisplayName("应用已关闭时直接回队")
    void shouldRequeueWithoutPublishingWhenContextIsInactive() {
        when(context.isActive()).thenReturn(false);
        var recoverer = new EagleRepublishRecoverer(template, 3, context);

        assertThatThrownBy(() -> recoverer.recover(message(), null))
                .isInstanceOf(ImmediateRequeueAmqpException.class);
        verifyNoInteractions(template);
    }

    @Test
    @DisplayName("异常链中有强制回队信号时保留原异常并回队")
    void shouldRequeueWithoutPublishingWhenCauseChainRequestsRequeue() {
        var failure = new IllegalStateException("listener failed", new ImmediateRequeueAmqpException("requeue"));

        assertThatThrownBy(() -> recoverer().recover(message(), failure))
                .isInstanceOf(ImmediateRequeueAmqpException.class)
                .hasCause(failure);
        verifyNoInteractions(template);
    }

    @Test
    @DisplayName("消费者线程中断时直接回队并保留中断标记")
    void shouldRequeueWithoutPublishingWhenThreadIsInterrupted() {
        var recoverer = recoverer();

        try {
            Thread.currentThread().interrupt();
            assertThatThrownBy(() -> recoverer.recover(message(), null))
                    .isInstanceOf(ImmediateRequeueAmqpException.class);
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
        verifyNoInteractions(template);
    }

    private EagleRepublishRecoverer recoverer() {
        when(context.isActive()).thenReturn(true);
        var recoverer = new EagleRepublishRecoverer(template, 3, context);
        recoverer.applyConfirmTimeout(Duration.ofSeconds(1));
        return recoverer;
    }

    private void respondToPublish(Message message, boolean ack) {
        doAnswer(invocation -> {
            CorrelationData correlation = invocation.getArgument(3);
            correlation.getFuture().complete(new CorrelationData.Confirm(ack, ack ? null : "nack"));
            return null;
        }).when(template).send(eq("events.dlx"), eq("events.processor"), same(message), any(CorrelationData.class));
    }

    private static Message message() {
        var properties = new MessageProperties();
        properties.setReceivedExchange("events");
        properties.setReceivedRoutingKey("created");
        properties.setConsumerQueue("events.processor");
        return new Message(new byte[] {1}, properties);
    }
}
