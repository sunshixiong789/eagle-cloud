package com.eagle.amqp.support;

import com.eagle.amqp.listener.AbstractAmqpListener;
import com.eagle.amqp.listener.AbstractDlqListener;
import com.eagle.amqp.properties.AmqpProperties;
import com.eagle.amqp.publisher.InMemoryDomainEventPublisher;
import com.eagle.amqp.publisher.RabbitDomainEventPublisher;
import com.eagle.common.event.BaseEvent;
import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.common.tenant.TenantProperties;
import com.eagle.common.tenant.TenantRuntime;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.MDC;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.ObjectProvider;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("AMQP 多租户上下文透传与隔离")
class AmqpTenantPropagationTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
        TenantRuntime.reset();
    }

    private static void enableTenant(String headerName) {
        TenantProperties props = new TenantProperties();
        props.setEnabled(true);
        props.setHeaderName(headerName);
        TenantRuntime.configureForTest(props);
    }

    @Test
    @DisplayName("RabbitDomainEventPublisher 开启多租户且事件带租户时写入 X-Tenant-Id Header")
    void shouldWriteTenantHeaderInRabbitPublisherWhenEventHasTenant() {
        enableTenant("X-Tenant-Id");
        RabbitTemplate rabbitTemplate = mock(RabbitTemplate.class);
        RabbitAdmin rabbitAdmin = mock(RabbitAdmin.class);
        ConnectionFactory connectionFactory = mock(ConnectionFactory.class);
        doAnswer(invocation -> {
            CorrelationData correlation = invocation.getArgument(3);
            correlation.getFuture().complete(new CorrelationData.Confirm(true, null));
            return null;
        }).when(rabbitTemplate).send(anyString(), anyString(), any(Message.class), any(CorrelationData.class));

        RabbitDomainEventPublisher publisher = new RabbitDomainEventPublisher(
                rabbitTemplate, rabbitAdmin, connectionFactory, new AmqpProperties(), objectMapper);

        SampleEvent event = new SampleEvent();
        event.setTenantId("t1");
        publisher.publish("demo", "sample.created", event);

        ArgumentCaptor<Message> messageCaptor = ArgumentCaptor.forClass(Message.class);
        verify(rabbitTemplate).send(eq("demo"), eq("sample.created"),
                messageCaptor.capture(), any(CorrelationData.class));
        assertThat(messageCaptor.getValue().getMessageProperties().getHeaders())
                .containsEntry("X-Tenant-Id", "t1");
    }

    @Test
    @DisplayName("RabbitDomainEventPublisher 事件无租户时回落线程上下文，忽略租户时不写入")
    void shouldFallbackToThreadContextAndRespectIgnoreFlagInRabbitPublisher() {
        enableTenant("X-Tenant-Id");
        RabbitTemplate rabbitTemplate = mock(RabbitTemplate.class);
        RabbitAdmin rabbitAdmin = mock(RabbitAdmin.class);
        ConnectionFactory connectionFactory = mock(ConnectionFactory.class);
        doAnswer(invocation -> {
            CorrelationData correlation = invocation.getArgument(3);
            correlation.getFuture().complete(new CorrelationData.Confirm(true, null));
            return null;
        }).when(rabbitTemplate).send(anyString(), anyString(), any(Message.class), any(CorrelationData.class));

        RabbitDomainEventPublisher publisher = new RabbitDomainEventPublisher(
                rabbitTemplate, rabbitAdmin, connectionFactory, new AmqpProperties(), objectMapper);

        TenantContextHolder.setTenantId("t1");
        SampleEvent fallbackEvent = new SampleEvent();
        fallbackEvent.setTenantId(null);
        publisher.publish("demo", "sample.created", fallbackEvent);

        SampleEvent ignoredEvent = new SampleEvent();
        ignoredEvent.setTenantId(null);
        TenantContextHolder.runIgnoringTenant(() -> publisher.publish("demo", "sample.ignored", ignoredEvent));

        ArgumentCaptor<Message> messageCaptor = ArgumentCaptor.forClass(Message.class);
        verify(rabbitTemplate).send(eq("demo"), eq("sample.created"),
                messageCaptor.capture(), any(CorrelationData.class));
        assertThat(messageCaptor.getValue().getMessageProperties().getHeaders())
                .containsEntry("X-Tenant-Id", "t1");

        ArgumentCaptor<Message> ignoredCaptor = ArgumentCaptor.forClass(Message.class);
        verify(rabbitTemplate).send(eq("demo"), eq("sample.ignored"),
                ignoredCaptor.capture(), any(CorrelationData.class));
        assertThat(ignoredCaptor.getValue().getMessageProperties().getHeaders())
                .doesNotContainKey("X-Tenant-Id");
    }

    @Test
    @DisplayName("InMemoryDomainEventPublisher 开启多租户时向 MessageProperties 写入 X-Tenant-Id 并派发隔离上下文")
    @SuppressWarnings("unchecked")
    void shouldWriteTenantHeaderInMemoryPublisher() {
        enableTenant("X-Tenant-Id");
        AmqpMessageDispatcher mockDispatcher = mock(AmqpMessageDispatcher.class);
        RecordingListener listener = new RecordingListener(new AmqpProperties());
        ObjectProvider<AbstractAmqpListener<?>> provider = mock(ObjectProvider.class);
        when(provider.stream()).thenReturn(Stream.of(listener));

        InMemoryDomainEventPublisher publisher = new InMemoryDomainEventPublisher(
                provider, new AmqpProperties(), objectMapper, mockDispatcher);

        TenantContextHolder.setTenantId("t1");
        SampleEvent event = new SampleEvent();
        publisher.publish("demo", "sample.created", event);

        ArgumentCaptor<Message> messageCaptor = ArgumentCaptor.forClass(Message.class);
        verify(mockDispatcher).dispatch(eq(listener), messageCaptor.capture());
        assertThat(messageCaptor.getValue().getMessageProperties().getHeaders())
                .containsEntry("X-Tenant-Id", "t1");
    }

    @Test
    @DisplayName("InMemoryDomainEventPublisher 单体内存派发全局事件时隔离外层租户且结束后恢复")
    @SuppressWarnings("unchecked")
    void shouldIsolateOuterTenantContextInMemoryDispatch() {
        enableTenant("X-Tenant-Id");
        AmqpMessageDispatcher realDispatcher = new AmqpMessageDispatcher(objectMapper);
        RecordingListener listener = new RecordingListener(new AmqpProperties());
        ObjectProvider<AbstractAmqpListener<?>> provider = mock(ObjectProvider.class);
        when(provider.stream()).thenAnswer(invocation -> Stream.of(listener));

        InMemoryDomainEventPublisher publisher = new InMemoryDomainEventPublisher(
                provider, new AmqpProperties(), objectMapper, realDispatcher);

        TenantContextHolder.setTenantId("t-outer");
        SampleEvent tenantEvent = new SampleEvent();
        tenantEvent.setTenantId("t1");
        publisher.publish("demo", "sample.created", tenantEvent);

        assertThat(listener.observedTenantId.get()).isEqualTo("t1");
        assertThat(TenantContextHolder.getTenantId()).isEqualTo("t-outer");

        SampleEvent globalEvent = new SampleEvent();
        globalEvent.setTenantId(null);
        TenantContextHolder.runIgnoringTenant(() -> {
            publisher.publish("demo", "sample.created", globalEvent);
            assertThat(TenantContextHolder.isIgnoreTenant()).isTrue();
        });

        assertThat(listener.observedTenantId.get()).isNull();
        assertThat(TenantContextHolder.getTenantId()).isEqualTo("t-outer");
        assertThat(TenantContextHolder.isIgnoreTenant()).isFalse();
    }

    @Test
    @DisplayName("AmqpMessageDispatcher：事件 JSON 带 tenantId 时绑定并在结束后恢复外层上下文")
    void shouldBindTenantFromEventJsonAndRestoreOuterContext() {
        enableTenant("X-Tenant-Id");
        AmqpMessageDispatcher dispatcher = new AmqpMessageDispatcher(objectMapper);
        RecordingListener listener = new RecordingListener(new AmqpProperties());

        TenantContextHolder.setTenantId("t-outer");
        Message message = MessageBuilder
                .withBody("""
                        {"eventId":"evt-1","tenantId":"t1"}
                        """.getBytes(StandardCharsets.UTF_8))
                .build();

        dispatcher.dispatch(listener, message);

        assertThat(listener.observedTenantId.get()).isEqualTo("t1");
        assertThat(listener.observedMdcTenantId.get()).isEqualTo("t1");
        assertThat(listener.observedIgnoreTenant.get()).isFalse();
        assertThat(TenantContextHolder.getTenantId()).isEqualTo("t-outer");
        assertThat(MDC.get(TenantContextHolder.MDC_TENANT_ID)).isEqualTo("t-outer");
    }

    @Test
    @DisplayName("AmqpMessageDispatcher：事件无 tenantId 时回落 AMQP Header 并在异常时仍恢复外层上下文")
    void shouldFallbackToAmqpHeaderAndRestoreOuterContextOnFailure() {
        enableTenant("X-Tenant-Id");
        AmqpMessageDispatcher dispatcher = new AmqpMessageDispatcher(objectMapper);
        AtomicReference<String> insideTenant = new AtomicReference<>();
        AbstractAmqpListener<SampleEvent> failingListener = new AbstractAmqpListener<>(new AmqpProperties()) {
            @Override
            protected String getTopic() {
                return "demo";
            }

            @Override
            protected String getConsumerGroup() {
                return "group";
            }

            @Override
            protected Class<SampleEvent> getEventClass() {
                return SampleEvent.class;
            }

            @Override
            protected void handle(SampleEvent event) {
                insideTenant.set(TenantContextHolder.getTenantId());
                throw new IllegalStateException("boom");
            }
        };

        TenantContextHolder.setTenantId("t-outer");
        Message message = MessageBuilder
                .withBody("""
                        {"eventId":"evt-2"}
                        """.getBytes(StandardCharsets.UTF_8))
                .setHeader("X-Tenant-Id", "t2")
                .build();

        assertThatThrownBy(() -> dispatcher.dispatch(failingListener, message))
                .isInstanceOf(IllegalStateException.class);
        assertThat(insideTenant.get()).isEqualTo("t2");
        assertThat(TenantContextHolder.getTenantId()).isEqualTo("t-outer");
    }

    @Test
    @DisplayName("AmqpMessageDispatcher：全局事件在外层已有租户时不污染消费者并在结束后恢复")
    void shouldClearTenantForGlobalEventAndRestoreOuterContext() {
        enableTenant("X-Tenant-Id");
        AmqpMessageDispatcher dispatcher = new AmqpMessageDispatcher(objectMapper);
        RecordingListener listener = new RecordingListener(new AmqpProperties());

        TenantContextHolder.setTenantId("t-outer");
        Message message = MessageBuilder
                .withBody("""
                        {"eventId":"evt-3"}
                        """.getBytes(StandardCharsets.UTF_8))
                .build();

        dispatcher.dispatch(listener, message);

        assertThat(listener.observedTenantId.get()).isNull();
        assertThat(listener.observedMdcTenantId.get()).isNull();
        assertThat(TenantContextHolder.getTenantId()).isEqualTo("t-outer");
        assertThat(MDC.get(TenantContextHolder.MDC_TENANT_ID)).isEqualTo("t-outer");
    }

    @Test
    @DisplayName("AmqpMessageDispatcher：DLQ 监听器同样恢复消息来源租户并在结束后恢复外层上下文")
    void shouldRestoreTenantContextForDlqListener() {
        enableTenant("X-Tenant-Id");
        AmqpMessageDispatcher dispatcher = new AmqpMessageDispatcher(objectMapper);
        RecordingDlqListener dlqListener = new RecordingDlqListener(new AmqpProperties());

        TenantContextHolder.setTenantId("t-outer");
        Message message = MessageBuilder
                .withBody("""
                        {"eventId":"evt-dlq"}
                        """.getBytes(StandardCharsets.UTF_8))
                .setHeader("X-Tenant-Id", "t-dlq")
                .build();

        dispatcher.dispatch(dlqListener, message);

        assertThat(dlqListener.observedTenantId.get()).isEqualTo("t-dlq");
        assertThat(TenantContextHolder.getTenantId()).isEqualTo("t-outer");
    }

    @Test
    @DisplayName("AmqpMessageDispatcher：非空非法租户 ID 拒绝重排且不触发消费者并恢复外层上下文")
    void shouldRejectInvalidTenantIdWithoutRequeue() {
        enableTenant("X-Tenant-Id");
        AmqpMessageDispatcher dispatcher = new AmqpMessageDispatcher(objectMapper);
        @SuppressWarnings("unchecked")
        AbstractAmqpListener<SampleEvent> listener = mock(AbstractAmqpListener.class);
        when(listener.resolveEventClass()).thenReturn(SampleEvent.class);

        TenantContextHolder.setTenantId("t-outer");
        Message invalidHeaderMsg = MessageBuilder
                .withBody("""
                        {"eventId":"evt-bad-header"}
                        """.getBytes(StandardCharsets.UTF_8))
                .setHeader("X-Tenant-Id", "__ROOT__")
                .build();

        assertThatThrownBy(() -> dispatcher.dispatch(listener, invalidHeaderMsg))
                .isInstanceOf(AmqpRejectAndDontRequeueException.class);
        assertThat(TenantContextHolder.getTenantId()).isEqualTo("t-outer");

        Message invalidJsonMsg = MessageBuilder
                .withBody("""
                        {"eventId":"evt-bad-json","tenantId":"bad tenant!"}
                        """.getBytes(StandardCharsets.UTF_8))
                .build();

        assertThatThrownBy(() -> dispatcher.dispatch(listener, invalidJsonMsg))
                .isInstanceOf(AmqpRejectAndDontRequeueException.class);
        verify(listener, never()).dispatch(any());
        assertThat(TenantContextHolder.getTenantId()).isEqualTo("t-outer");
    }

    @Test
    @DisplayName("支持自定义租户 Header 名透传")
    void shouldRespectCustomHeaderName() {
        enableTenant("X-Custom-Tenant");
        RabbitTemplate rabbitTemplate = mock(RabbitTemplate.class);
        RabbitAdmin rabbitAdmin = mock(RabbitAdmin.class);
        ConnectionFactory connectionFactory = mock(ConnectionFactory.class);
        doAnswer(invocation -> {
            CorrelationData correlation = invocation.getArgument(3);
            correlation.getFuture().complete(new CorrelationData.Confirm(true, null));
            return null;
        }).when(rabbitTemplate).send(anyString(), anyString(), any(Message.class), any(CorrelationData.class));

        RabbitDomainEventPublisher publisher = new RabbitDomainEventPublisher(
                rabbitTemplate, rabbitAdmin, connectionFactory, new AmqpProperties(), objectMapper);

        SampleEvent event = new SampleEvent();
        event.setTenantId("tenant-9");
        publisher.publish("demo", "sample.created", event);

        ArgumentCaptor<Message> messageCaptor = ArgumentCaptor.forClass(Message.class);
        verify(rabbitTemplate).send(eq("demo"), eq("sample.created"),
                messageCaptor.capture(), any(CorrelationData.class));
        assertThat(messageCaptor.getValue().getMessageProperties().getHeaders())
                .containsEntry("X-Custom-Tenant", "tenant-9")
                .doesNotContainKey("X-Tenant-Id");

        AmqpMessageDispatcher dispatcher = new AmqpMessageDispatcher(objectMapper);
        RecordingListener listener = new RecordingListener(new AmqpProperties());
        Message message = MessageBuilder
                .withBody("""
                        {"eventId":"evt-custom"}
                        """.getBytes(StandardCharsets.UTF_8))
                .setHeader("X-Custom-Tenant", "tenant-9")
                .build();
        dispatcher.dispatch(listener, message);
        assertThat(listener.observedTenantId.get()).isEqualTo("tenant-9");
    }

    @Test
    @DisplayName("多租户关闭时不写 Header 且派发期不改写线程上下文")
    void shouldNotTouchHeaderOrContextWhenDisabled() {
        TenantRuntime.reset();
        RabbitTemplate rabbitTemplate = mock(RabbitTemplate.class);
        RabbitAdmin rabbitAdmin = mock(RabbitAdmin.class);
        ConnectionFactory connectionFactory = mock(ConnectionFactory.class);
        doAnswer(invocation -> {
            CorrelationData correlation = invocation.getArgument(3);
            correlation.getFuture().complete(new CorrelationData.Confirm(true, null));
            return null;
        }).when(rabbitTemplate).send(anyString(), anyString(), any(Message.class), any(CorrelationData.class));

        RabbitDomainEventPublisher publisher = new RabbitDomainEventPublisher(
                rabbitTemplate, rabbitAdmin, connectionFactory, new AmqpProperties(), objectMapper);

        TenantContextHolder.setTenantId("t-outer");
        SampleEvent event = new SampleEvent();
        event.setTenantId("t1");
        publisher.publish("demo", "sample.created", event);

        ArgumentCaptor<Message> messageCaptor = ArgumentCaptor.forClass(Message.class);
        verify(rabbitTemplate).send(eq("demo"), eq("sample.created"),
                messageCaptor.capture(), any(CorrelationData.class));
        assertThat(messageCaptor.getValue().getMessageProperties().getHeaders())
                .doesNotContainKey("X-Tenant-Id");

        AmqpMessageDispatcher dispatcher = new AmqpMessageDispatcher(objectMapper);
        RecordingListener listener = new RecordingListener(new AmqpProperties());
        dispatcher.dispatch(listener, MessageBuilder
                .withBody("""
                        {"eventId":"evt-disabled","tenantId":"t1"}
                        """.getBytes(StandardCharsets.UTF_8))
                .build());

        assertThat(listener.observedTenantId.get()).isEqualTo("t-outer");
    }

    static class SampleEvent extends BaseEvent {
    }

    static class RecordingListener extends AbstractAmqpListener<SampleEvent> {
        final AtomicReference<String> observedTenantId = new AtomicReference<>();
        final AtomicReference<String> observedMdcTenantId = new AtomicReference<>();
        final AtomicBoolean observedIgnoreTenant = new AtomicBoolean(true);

        RecordingListener(AmqpProperties properties) {
            super(properties);
        }

        @Override
        protected String getTopic() {
            return "demo";
        }

        @Override
        protected String getConsumerGroup() {
            return "sample_group";
        }

        @Override
        protected Class<SampleEvent> getEventClass() {
            return SampleEvent.class;
        }

        @Override
        protected void handle(SampleEvent event) {
            observedTenantId.set(TenantContextHolder.getTenantId());
            observedMdcTenantId.set(MDC.get(TenantContextHolder.MDC_TENANT_ID));
            observedIgnoreTenant.set(TenantContextHolder.isIgnoreTenant());
        }
    }

    static class RecordingDlqListener extends AbstractDlqListener<SampleEvent> {
        final AtomicReference<String> observedTenantId = new AtomicReference<>();

        RecordingDlqListener(AmqpProperties properties) {
            super(properties);
        }

        @Override
        protected String getOriginalTopic() {
            return "demo";
        }

        @Override
        protected String getOriginalConsumerGroup() {
            return "sample_group";
        }

        @Override
        protected Class<SampleEvent> getEventClass() {
            return SampleEvent.class;
        }

        @Override
        protected void handleDeadLetter(SampleEvent event, int totalAttempts) {
            observedTenantId.set(TenantContextHolder.getTenantId());
        }
    }
}
