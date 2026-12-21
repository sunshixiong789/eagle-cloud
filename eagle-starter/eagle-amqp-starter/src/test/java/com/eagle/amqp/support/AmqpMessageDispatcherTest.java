package com.eagle.amqp.support;

import com.eagle.amqp.listener.AbstractAmqpListener;
import com.eagle.amqp.listener.AbstractDlqListener;
import com.eagle.amqp.properties.AmqpProperties;
import com.eagle.common.event.BaseEvent;
import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.common.tenant.TenantProperties;
import com.eagle.common.tenant.TenantRuntime;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.ImmediateRequeueAmqpException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.function.ObjIntConsumer;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("AMQP 消息分发")
class AmqpMessageDispatcherTest {

    private static final String EVENT_ID = "event-42";
    private static final String VALID_JSON = """
            {"eventId":"event-42"}
            """;

    @Mock
    AbstractAmqpListener<SampleEvent> listener;
    @Mock
    ObjIntConsumer<SampleEvent> deadLetters;

    private final AmqpMessageDispatcher dispatcher = new AmqpMessageDispatcher(new ObjectMapper());

    @Test
    @DisplayName("同一事件失败重试使用相同标识并恢复线程外层上下文")
    void shouldRestoreContextWhenDeliveryIsRetried() {
        when(listener.resolveEventClass()).thenReturn(SampleEvent.class);
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        org.mockito.Mockito.doAnswer(call -> {
            assertThat(org.slf4j.MDC.get("event.id")).isEqualTo(EVENT_ID);
            if (calls.incrementAndGet() == 1) {
                throw new IllegalStateException("retry");
            }
            return null;
        }).when(listener).dispatch(any());
        try (var ignored = org.slf4j.MDC.putCloseable("event.id", "outer")) {
            assertThatThrownBy(() -> dispatcher.dispatch(listener, message(VALID_JSON)))
                    .isInstanceOf(IllegalStateException.class);
            assertThat(org.slf4j.MDC.get("event.id")).isEqualTo("outer");
            dispatcher.dispatch(listener, message(VALID_JSON));
            assertThat(org.slf4j.MDC.get("event.id")).isEqualTo("outer");
            assertThat(calls.get()).isEqualTo(2);
        }
    }

    @Test
    @DisplayName("有效消息反序列化后保留原事件 ID")
    void shouldPreserveEventIdWhenMessageIsValid() {
        when(listener.resolveEventClass()).thenReturn(SampleEvent.class);

        dispatcher.dispatch(listener, message(VALID_JSON));

        ArgumentCaptor<SampleEvent> event = ArgumentCaptor.forClass(SampleEvent.class);
        verify(listener).dispatch(event.capture());
        assertThat(event.getValue().getEventId()).isEqualTo(EVENT_ID);
    }

    @Test
    @DisplayName("业务处理异常原样交给上层重试策略")
    void shouldPropagateFailureWhenMainHandlerThrows() {
        when(listener.resolveEventClass()).thenReturn(SampleEvent.class);
        var failure = new IllegalStateException("temporary failure");
        doThrow(failure).when(listener).dispatch(any(SampleEvent.class));

        assertThatThrownBy(() -> dispatcher.dispatch(listener, message(VALID_JSON))).isSameAs(failure);
    }

    @Test
    @DisplayName("主队列报文无法解析时通知失败钩子并拒绝重排")
    void shouldRejectMessageWhenMainQueueBodyIsMalformed() {
        when(listener.resolveEventClass()).thenReturn(SampleEvent.class);
        Message malformed = message("invalid-json");

        assertThatThrownBy(() -> dispatcher.dispatch(listener, malformed))
                .isInstanceOf(AmqpRejectAndDontRequeueException.class)
                .hasNoCause().hasMessageNotContaining("invalid-json");

        verify(listener).notifyDeserializationFailed(eq(malformed), eq("invalid-json"), any(JacksonException.class));
        verify(listener, never()).dispatch(any());
    }

    @ParameterizedTest
    @MethodSource("attemptHeaders")
    @DisplayName("向死信处理器传递重试次数，兼容 Broker 头和缺失头")
    void shouldResolveAttemptsWhenDispatchingDeadLetter(Map<String, Object> headers, int attempts) {
        MessageBuilder builder = MessageBuilder.withBody(VALID_JSON.getBytes(StandardCharsets.UTF_8));
        headers.forEach(builder::setHeader);

        dispatcher.dispatch(new SampleDlqListener(deadLetters), builder.build());

        ArgumentCaptor<SampleEvent> event = ArgumentCaptor.forClass(SampleEvent.class);
        verify(deadLetters).accept(event.capture(), eq(attempts));
        assertThat(event.getValue().getEventId()).isEqualTo(EVENT_ID);
    }

    @Test
    @DisplayName("死信正文或回落头部的租户无效时隔离原件，恢复外层租户并继续处理全局事件")
    void shouldQuarantineInvalidTenantWhenDeadLetterIsParseable() {
        var props = new TenantProperties();
        props.setEnabled(true);
        TenantRuntime.configureForTest(props);
        TenantContextHolder.setTenantId("outer");
        try {
            var rows = new java.util.HashMap<String, byte[]>();
            var target = new SampleDlqListener(deadLetters);
            var quarantine = new DeadLetterQuarantine((id, queue, bytes) -> rows.putIfAbsent(id, bytes) == null,
                    null, queue -> { throw new AssertionError(queue); });
            var guarded = new AmqpMessageDispatcher(new ObjectMapper(), quarantine);
            var invalid = message("{\"tenantId\":\"bad id\",\"eventId\":\"body\"}");
            var header = message(VALID_JSON);
            header.getMessageProperties().setHeader(TenantRuntime.getHeaderName(), "bad id");
            for (var item : List.of(invalid, header, invalid, header)) {
                guarded.dispatch(target, item);
                assertThat(TenantContextHolder.getTenantId()).isEqualTo("outer");
            }
            assertThat(rows.values()).containsExactlyInAnyOrder(invalid.getBody(), header.getBody());
            verifyNoInteractions(deadLetters);
            guarded.dispatch(target, message(VALID_JSON));
            verify(deadLetters).accept(any(), org.mockito.ArgumentMatchers.anyInt());
        } finally {
            TenantContextHolder.clear();
            TenantRuntime.reset();
        }
    }

    @Test
    @DisplayName("隔离以原始字节去重，重新装配后重复投递也只告警一次，后续正常消息继续处理")
    void shouldQuarantineOnceWhenDeadLetterIsMalformed() {
        var rows = new java.util.HashMap<String, byte[]>();
        var alerts = new java.util.ArrayList<com.eagle.common.alert.AlertEvent>();
        var target = new SampleDlqListener(deadLetters);
        for (int i = 0; i < 2; i++) {
            var quarantine = new DeadLetterQuarantine((id, queue, bytes) -> rows.putIfAbsent(id, bytes) == null,
                    alerts::add, queue -> { throw new AssertionError(queue); });
            new AmqpMessageDispatcher(new ObjectMapper(), quarantine).dispatch(target, message("private-marker"));
        }
        assertThat(rows).hasSize(1);
        assertThat(rows.keySet().iterator().next()).matches("[0-9a-f]{64}");
        assertThat(rows.values().iterator().next()).isEqualTo("private-marker".getBytes(StandardCharsets.UTF_8));
        assertThat(alerts).hasSize(1);
        assertThat(alerts.toString()).doesNotContain("private-marker");
        verifyNoInteractions(deadLetters);
        dispatcher.dispatch(target, message(VALID_JSON));
        verify(deadLetters).accept(any(SampleEvent.class), eq(0));
    }

    @Test
    @DisplayName("隔离存储失败只尝试三次，退避后告警停队并保留原消息")
    void shouldStopOnlyFailedQueueWhenQuarantineIsUnavailable() {
        var delays = new java.util.ArrayList<Long>();
        var stopped = new java.util.ArrayList<String>();
        var alerts = new java.util.ArrayList<com.eagle.common.alert.AlertEvent>();
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        var target = new SampleDlqListener(deadLetters);
        var quarantine = new DeadLetterQuarantine((id, queue, bytes) -> {
            calls.incrementAndGet();
            throw new IllegalStateException("private-marker");
        }, alerts::add, stopped::add, delays::add);
        var guarded = new AmqpMessageDispatcher(new ObjectMapper(), quarantine);
        assertThatThrownBy(() -> guarded.dispatch(target, message("null")))
                .isInstanceOf(ImmediateRequeueAmqpException.class).hasNoCause();
        assertThat(calls.get()).isEqualTo(3);
        assertThat(delays).containsExactly(1000L, 2000L);
        assertThat(stopped).containsExactly(target.resolveDlqName());
        assertThat(alerts).hasSize(1);
        assertThat(alerts.toString()).doesNotContain("private-marker");
        verifyNoInteractions(deadLetters);
    }

    @Test
    @DisplayName("死信处理失败时回到原队列并保留原因")
    void shouldRequeueWhenDeadLetterHandlerThrows() {
        var failure = new IllegalStateException("handler unavailable");
        doThrow(failure).when(deadLetters).accept(any(SampleEvent.class), eq(0));

        assertThatThrownBy(() -> dispatcher.dispatch(new SampleDlqListener(deadLetters), message(VALID_JSON)))
                .isInstanceOf(ImmediateRequeueAmqpException.class)
                .hasCause(failure);
    }

    private static Stream<Arguments> attemptHeaders() {
        return Stream.of(
                Arguments.of(Map.of(AbstractDlqListener.ATTEMPTS_HEADER, 5,
                        "x-death", List.of(Map.of("count", 3L))), 5),
                Arguments.of(Map.of("x-death", List.of(Map.of("count", 3L))), 3),
                Arguments.of(Map.of("x-death", List.of()), 0),
                Arguments.of(Map.of("x-death", List.of("unexpected")), 0),
                Arguments.of(Map.of("x-death", List.of(Map.of("count", "invalid"))), 0),
                Arguments.of(Map.of(), 0)
        );
    }

    private static Message message(String body) {
        return new Message(body.getBytes(StandardCharsets.UTF_8));
    }

    static class SampleEvent extends BaseEvent {
    }

    private static class SampleDlqListener extends AbstractDlqListener<SampleEvent> {

        private final ObjIntConsumer<SampleEvent> handler;

        SampleDlqListener(ObjIntConsumer<SampleEvent> handler) {
            super(new AmqpProperties());
            this.handler = handler;
        }

        @Override
        protected String getOriginalTopic() {
            return "sample";
        }

        @Override
        protected String getOriginalConsumerGroup() {
            return "processor";
        }

        @Override
        protected Class<SampleEvent> getEventClass() {
            return SampleEvent.class;
        }

        @Override
        protected void handleDeadLetter(SampleEvent event, int totalAttempts) {
            handler.accept(event, totalAttempts);
        }
    }
}
