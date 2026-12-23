package com.eagle.amqp;

import com.eagle.amqp.config.EagleAmqpAutoConfiguration;
import com.eagle.amqp.exception.AmqpErrorCode;
import com.eagle.amqp.listener.AbstractAmqpListener;
import com.eagle.amqp.listener.AbstractDlqListener;
import com.eagle.amqp.properties.AmqpProperties;
import com.eagle.amqp.support.MalformedMessageStore;
import com.eagle.common.event.BaseEvent;
import com.eagle.common.exception.ServiceException;
import org.aopalliance.aop.Advice;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.Exchange;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.listener.RabbitListenerEndpointRegistry;
import org.springframework.amqp.rabbit.listener.SimpleMessageListenerContainer;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.rabbitmq.autoconfigure.RabbitAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("AMQP 消费端点注册与拓扑声明")
class AmqpListenerRegistrationTest {

    private static final String EXCHANGE = "dev_demo";
    private static final String MAIN_QUEUE = "dev_demo.worker";
    private static final String DLX = "dev_demo.dlx";
    private static final String DLQ = "dev_demo.worker.dlq";
    private static final String ROUTING_KEY = "sample.created";
    private static final String EVENT_ID = "message-42";

    private final RabbitAdmin admin = mock(RabbitAdmin.class);
    private final ConnectionFactory connectionFactory = mock(ConnectionFactory.class);
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(RabbitAutoConfiguration.class, EagleAmqpAutoConfiguration.class))
            .withBean(RabbitAdmin.class, () -> admin)
            .withBean(ConnectionFactory.class, () -> connectionFactory)
            .withBean(ObjectMapper.class, ObjectMapper::new)
            .withPropertyValues("eagle.amqp.exchange-prefix=dev_",
                    "spring.rabbitmq.listener.simple.auto-startup=false",
                    "spring.rabbitmq.listener.simple.retry.enabled=true");

    @Test
    @DisplayName("只有主消费者时仍声明死信落点，并通过启用重试的容器交付消息")
    void shouldDeclareBothQueuesAndDeliverWhenOnlyMainConsumerExists() {
        runner.withBean(SampleConsumer.class).run(context -> {
            var registry = context.getBean(RabbitListenerEndpointRegistry.class);
            assertThat(registry.getListenerContainerIds()).containsExactly(MAIN_QUEUE);
            var container = (SimpleMessageListenerContainer) registry.getListenerContainer(MAIN_QUEUE);
            assertThat(container.getQueueNames()).containsExactly(MAIN_QUEUE);
            assertThat(container).extracting("adviceChain")
                    .isInstanceOfSatisfying(Advice[].class, advice -> assertThat(advice).isNotEmpty());

            var exchanges = ArgumentCaptor.forClass(TopicExchange.class);
            var mainQueue = ArgumentCaptor.forClass(Queue.class);
            var mainBinding = ArgumentCaptor.forClass(Binding.class);
            var deadLetterQueue = ArgumentCaptor.forClass(Queue.class);
            var deadLetterBinding = ArgumentCaptor.forClass(Binding.class);
            var declaration = inOrder(admin);
            declaration.verify(admin, times(2)).declareExchange(exchanges.capture());
            declaration.verify(admin).declareQueue(mainQueue.capture());
            declaration.verify(admin).declareBinding(mainBinding.capture());
            declaration.verify(admin).declareQueue(deadLetterQueue.capture());
            declaration.verify(admin).declareBinding(deadLetterBinding.capture());
            declaration.verifyNoMoreInteractions();

            assertExchanges(exchanges.getAllValues());
            assertQueue(mainQueue.getValue(), MAIN_QUEUE, false);
            assertThat(mainQueue.getValue().getArguments()).containsExactlyInAnyOrderEntriesOf(Map.of(
                    "x-dead-letter-exchange", DLX, "x-dead-letter-routing-key", MAIN_QUEUE));
            assertBinding(mainBinding.getValue(), MAIN_QUEUE, EXCHANGE, ROUTING_KEY);
            assertDeadLetterTopology(deadLetterQueue.getValue(), deadLetterBinding.getValue());

            container.getMessageListener().onMessage(message());

            assertThat(context.getBean(SampleConsumer.class).handled).containsExactly(EVENT_ID);
            verify(connectionFactory, never()).createConnection();
        });
    }

    @Test
    @DisplayName("独立死信消费者只声明死信队列，使用无重试容器并收到原尝试次数")
    void shouldDeclareOnlyDeadLetterQueueAndDeliverWhenMainConsumerIsAbsent() {
        runner.withBean(MalformedMessageStore.class, () -> (id, queue, payload) -> true)
                .withBean(SampleDeadLetterConsumer.class).run(context -> {
            var registry = context.getBean(RabbitListenerEndpointRegistry.class);
            assertThat(registry.getListenerContainerIds()).containsExactly(DLQ);
            var container = (SimpleMessageListenerContainer) registry.getListenerContainer(DLQ);
            assertThat(container.getQueueNames()).containsExactly(DLQ);
            assertThat(container).extracting("adviceChain")
                    .isInstanceOfSatisfying(Advice[].class, advice -> assertThat(advice).isEmpty());

            var exchanges = ArgumentCaptor.forClass(TopicExchange.class);
            var queue = ArgumentCaptor.forClass(Queue.class);
            var binding = ArgumentCaptor.forClass(Binding.class);
            verify(admin, times(2)).declareExchange(exchanges.capture());
            verify(admin).declareQueue(queue.capture());
            verify(admin).declareBinding(binding.capture());
            assertExchanges(exchanges.getAllValues());
            assertDeadLetterTopology(queue.getValue(), binding.getValue());

            Message deadLetter = MessageBuilder.fromMessage(message())
                    .setHeader(AbstractDlqListener.ATTEMPTS_HEADER, 4)
                    .build();
            container.getMessageListener().onMessage(deadLetter);

            assertThat(context.getBean(SampleDeadLetterConsumer.class).handled)
                    .containsExactly(new DeadLetter(EVENT_ID, 4));
            verify(connectionFactory, never()).createConnection();
        });
    }

    @Test
    @DisplayName("主消费者和守护同一主队列的死信消费者可同时注册")
    void shouldRegisterBothEndpointsWhenDeadLetterConsumerUsesSameMainQueue() {
        runner.withBean(MalformedMessageStore.class, () -> (id, queue, payload) -> true)
                .withBean(SampleConsumer.class).withBean(SampleDeadLetterConsumer.class).run(context -> {
            var registry = context.getBean(RabbitListenerEndpointRegistry.class);
            assertThat(registry.getListenerContainerIds()).containsExactlyInAnyOrder(MAIN_QUEUE, DLQ);
        });
    }

    @Test
    @DisplayName("注册了死信消费者但缺少 MalformedMessageStore 时在拓扑声明前快速失败")
    void shouldFailFastWhenDlqListenerLacksMalformedMessageStore() {
        runner.withBean(SampleDeadLetterConsumer.class).run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).isInstanceOfSatisfying(ServiceException.class, error -> {
                assertThat(error.getErrorCode()).isEqualTo(AmqpErrorCode.CONSUMER_INIT_FAILED);
                assertThat(error.getCause()).isInstanceOf(IllegalStateException.class)
                        .hasMessageContaining("MalformedMessageStore");
            });
            verify(admin, never()).declareExchange(any(Exchange.class));
            verify(admin, never()).declareQueue(any(Queue.class));
            verify(admin, never()).declareBinding(any(Binding.class));
        });
    }

    @Test
    @DisplayName("后续主消费者的队列重复时，在任何拓扑声明前拒绝启动")
    void shouldRejectStartupBeforeDeclaringTopologyWhenConsumersShareQueue() {
        runner.withBean("mainConsumer", SampleConsumer.class).withBean("otherConsumer", SampleConsumer.class)
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure()).isInstanceOfSatisfying(ServiceException.class, error -> {
                        assertThat(error.getErrorCode()).isEqualTo(AmqpErrorCode.CONSUMER_INIT_FAILED);
                        assertThat(error.getCause()).isInstanceOf(IllegalStateException.class)
                                .hasMessageContaining(MAIN_QUEUE);
                    });
                    verify(admin, never()).declareExchange(any(Exchange.class));
                    verify(admin, never()).declareQueue(any(Queue.class));
                    verify(admin, never()).declareBinding(any(Binding.class));
                });
    }

    @Test
    @DisplayName("主队列声明失败时中止启动，不再声明绑定或死信队列")
    void shouldAbortStartupWhenMainQueueDeclarationFails() {
        var failure = new AmqpException("could not declare main queue");
        when(admin.declareQueue(argThat(queue -> MAIN_QUEUE.equals(queue.getName())))).thenThrow(failure);

        runner.withBean(SampleConsumer.class).run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).isSameAs(failure);
            verify(admin, never()).declareBinding(any(Binding.class));
            verify(admin, never()).declareQueue(argThat(queue -> DLQ.equals(queue.getName())));
        });
    }

    private static void assertExchanges(List<TopicExchange> exchanges) {
        assertThat(exchanges).extracting(TopicExchange::getName).containsExactly(EXCHANGE, DLX);
        assertThat(exchanges).allSatisfy(exchange -> {
            assertThat(exchange.isDurable()).isTrue();
            assertThat(exchange.isAutoDelete()).isFalse();
            assertThat(exchange.isIgnoreDeclarationExceptions()).isFalse();
        });
    }

    private static void assertDeadLetterTopology(Queue queue, Binding binding) {
        assertQueue(queue, DLQ, true);
        assertThat(queue.getArguments()).isEmpty();
        assertBinding(binding, DLQ, DLX, MAIN_QUEUE);
    }

    private static void assertQueue(Queue queue, String name, boolean ignoreDeclarationExceptions) {
        assertThat(queue.getName()).isEqualTo(name);
        assertThat(queue.isDurable()).isTrue();
        assertThat(queue.isExclusive()).isFalse();
        assertThat(queue.isAutoDelete()).isFalse();
        assertThat(queue.isIgnoreDeclarationExceptions()).isEqualTo(ignoreDeclarationExceptions);
    }

    private static void assertBinding(Binding binding, String destination, String exchange, String routingKey) {
        assertThat(binding.getDestinationType()).isEqualTo(Binding.DestinationType.QUEUE);
        assertThat(binding.getDestination()).isEqualTo(destination);
        assertThat(binding.getExchange()).isEqualTo(exchange);
        assertThat(binding.getRoutingKey()).isEqualTo(routingKey);
        assertThat(binding.isIgnoreDeclarationExceptions()).isFalse();
    }

    private static Message message() {
        return new Message("""
                {"eventId":"message-42"}
                """.getBytes(UTF_8));
    }

    static class SampleEvent extends BaseEvent {
    }

    static class SampleConsumer extends AbstractAmqpListener<SampleEvent> {

        private final List<String> handled = new ArrayList<>();

        SampleConsumer(AmqpProperties properties) {
            super(properties);
        }

        @Override
        protected String getTopic() {
            return "demo";
        }

        @Override
        protected String getConsumerGroup() {
            return "worker";
        }

        @Override
        protected String getRoutingKey() {
            return ROUTING_KEY;
        }

        @Override
        protected Class<SampleEvent> getEventClass() {
            return SampleEvent.class;
        }

        @Override
        protected void handle(SampleEvent event) {
            handled.add(event.getEventId());
        }
    }

    static class SampleDeadLetterConsumer extends AbstractDlqListener<SampleEvent> {

        private final List<DeadLetter> handled = new ArrayList<>();

        SampleDeadLetterConsumer(AmqpProperties properties) {
            super(properties);
        }

        @Override
        protected String getOriginalTopic() {
            return "demo";
        }

        @Override
        protected String getOriginalConsumerGroup() {
            return "worker";
        }

        @Override
        protected Class<SampleEvent> getEventClass() {
            return SampleEvent.class;
        }

        @Override
        protected void handleDeadLetter(SampleEvent event, int totalAttempts) {
            handled.add(new DeadLetter(event.getEventId(), totalAttempts));
        }
    }

    private record DeadLetter(String eventId, int attempts) {
    }
}
