package com.eagle.amqp.publisher;

import com.eagle.amqp.config.AmqpListenerRegistrar;
import com.eagle.amqp.config.EagleAmqpAutoConfiguration;
import com.eagle.amqp.listener.AbstractAmqpListener;
import com.eagle.amqp.listener.AbstractDlqListener;
import com.eagle.amqp.properties.AmqpProperties;
import com.eagle.common.event.BaseEvent;
import com.eagle.common.exception.ServiceException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("进程内 AMQP 领域事件发布器")
class InMemoryDomainEventPublisherTest {

    static class RequiredAccountEvent extends ProducerAccountEvent implements RequiresSubscriber {
    }

    @Test
    @DisplayName("必达事件仅匹配死信或其他主题时发布失败，恢复主路由后可重投同一事件")
    void shouldRetryRequiredEventWhenMatchingSubscriberReturns() {
        new ApplicationContextRunner()
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean("otherTopicConsumer", OtherTopicConsumer.class)
                .withBean("dlqConsumer", SampleDlqConsumer.class)
                .withConfiguration(AutoConfigurations.of(EagleAmqpAutoConfiguration.class))
                .withPropertyValues("eagle.amqp.transport=in-memory")
                .run(context -> {
                    DomainEventPublisher publisher = context.getBean(DomainEventPublisher.class);
                    var event = new RequiredAccountEvent();
                    event.setEventId("evt-retry");
                    assertThatThrownBy(() -> publisher.publish("eagle_auth_events", "account.registered", event))
                            .isInstanceOf(ServiceException.class);
                    publisher.publish("eagle_auth_events", "optional", new ProducerAccountEvent());

                    var consumer = new SampleAccountConsumer(context.getBean(AmqpProperties.class));
                    context.getBeanFactory().registerSingleton("restoredConsumer", consumer);
                    assertThatThrownBy(() -> publisher.publish("eagle_auth_events", "account.deleted", event))
                            .isInstanceOf(ServiceException.class);
                    publisher.publish("eagle_auth_events", "account.registered", event);
                    assertThat(consumer.getReceived()).extracting(BaseEvent::getEventId).containsExactly("evt-retry");
                    assertThat(context.getBean(SampleDlqConsumer.class).getCount().get()).isZero();
                });
    }

    @Test
    @DisplayName("transport=in-memory 时无需 Rabbit ConnectionFactory 即可装配并路由事件")
    void shouldWireInMemoryPublisherWithoutRabbitConnectionFactory() {
        new ApplicationContextRunner()
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean("registeredConsumer", SampleAccountConsumer.class)
                .withBean("otherTopicConsumer", OtherTopicConsumer.class)
                .withBean("dlqConsumer", SampleDlqConsumer.class)
                .withConfiguration(AutoConfigurations.of(EagleAmqpAutoConfiguration.class))
                .withPropertyValues(
                        "eagle.amqp.transport=in-memory",
                        "eagle.amqp.exchange-prefix=dev_")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(DomainEventPublisher.class);
                    assertThat(context.getBean(DomainEventPublisher.class))
                            .isInstanceOf(InMemoryDomainEventPublisher.class);
                    assertThat(context).doesNotHaveBean(AmqpListenerRegistrar.class);

                    DomainEventPublisher publisher = context.getBean(DomainEventPublisher.class);
                    ProducerAccountEvent event = new ProducerAccountEvent();
                    event.setEventId("evt-100");
                    event.setUsername("alice");

                    publisher.publish("eagle_auth_events", "account.registered", event);

                    SampleAccountConsumer consumer = context.getBean(SampleAccountConsumer.class);
                    assertThat(consumer.getReceived()).hasSize(1);
                    assertThat(consumer.getReceived().getFirst().getEventId()).isEqualTo("evt-100");
                    assertThat(consumer.getReceived().getFirst().getUsername()).isEqualTo("alice");
                    assertThat(context.getBean(OtherTopicConsumer.class).getCount().get()).isZero();
                    assertThat(context.getBean(SampleDlqConsumer.class).getCount().get()).isZero();
                });
    }

    @Test
    @DisplayName("同 exchange 多个独立消费者各自执行，一个失败不阻断另一个且最终重抛异常")
    void shouldIsolateConsumersAndRethrowFirstFailure() {
        new ApplicationContextRunner()
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean("failingConsumer", FailingConsumer.class,
                        () -> new FailingConsumer(new AmqpProperties()))
                .withBean("succeedingConsumer", SampleAccountConsumer.class,
                        () -> new SampleAccountConsumer(new AmqpProperties()))
                .withConfiguration(AutoConfigurations.of(EagleAmqpAutoConfiguration.class))
                .withPropertyValues("eagle.amqp.transport=in-memory")
                .run(context -> {
                    DomainEventPublisher publisher = context.getBean(DomainEventPublisher.class);
                    ProducerAccountEvent event = new ProducerAccountEvent();
                    event.setUsername("bob");

                    assertThatThrownBy(() -> publisher.publish("eagle_auth_events", "account.registered", event))
                            .isInstanceOf(IllegalStateException.class)
                            .hasMessage("simulated failure");

                    assertThat(context.getBean(SampleAccountConsumer.class).getReceived())
                            .extracting(ConsumerAccountMessage::getUsername)
                            .containsExactly("bob");
                });
    }

    @Test
    @DisplayName("默认 publish(topic, event) 使用 # 路由键匹配全部同 topic 消费者")
    void shouldMatchWildcardWhenRoutingKeyOmitted() {
        new ApplicationContextRunner()
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean("wildcardConsumer", WildcardAuthConsumer.class,
                        () -> new WildcardAuthConsumer(new AmqpProperties()))
                .withConfiguration(AutoConfigurations.of(EagleAmqpAutoConfiguration.class))
                .withPropertyValues("eagle.amqp.transport=in-memory")
                .run(context -> {
                    DomainEventPublisher publisher = context.getBean(DomainEventPublisher.class);
                    ProducerAccountEvent event = new ProducerAccountEvent();
                    event.setUsername("carol");

                    publisher.publish("eagle_auth_events", event);

                    assertThat(context.getBean(WildcardAuthConsumer.class).getReceived())
                            .extracting(ConsumerAccountMessage::getUsername)
                            .containsExactly("carol");
                });
    }

    @Test
    @DisplayName("事件序列化失败时抛出 PUBLISH_FAILED ServiceException")
    void shouldThrowPublishFailedWhenSerializationFails() {
        new ApplicationContextRunner()
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withConfiguration(AutoConfigurations.of(EagleAmqpAutoConfiguration.class))
                .withPropertyValues("eagle.amqp.transport=in-memory")
                .run(context -> {
                    DomainEventPublisher publisher = context.getBean(DomainEventPublisher.class);
                    UnserializableEvent badEvent = new UnserializableEvent();

                    assertThatThrownBy(() -> publisher.publish("eagle_auth_events", badEvent))
                            .isInstanceOf(ServiceException.class);
                });
    }

    static class ProducerAccountEvent extends BaseEvent {
        private String username = "";

        public String getUsername() {
            return username;
        }

        public void setUsername(String username) {
            this.username = username;
        }
    }

    static class ConsumerAccountMessage extends BaseEvent {
        private String username = "";

        public String getUsername() {
            return username;
        }

        public void setUsername(String username) {
            this.username = username;
        }
    }

    static class UnserializableEvent extends BaseEvent {
        public String getBroken() {
            throw new IllegalStateException("cannot serialize");
        }
    }

    static class SampleAccountConsumer extends AbstractAmqpListener<ConsumerAccountMessage> {

        private final List<ConsumerAccountMessage> received = new ArrayList<>();

        SampleAccountConsumer(AmqpProperties properties) {
            super(properties);
        }

        @Override
        protected String getTopic() {
            return "eagle_auth_events";
        }

        @Override
        protected String getConsumerGroup() {
            return "sample_registered";
        }

        @Override
        protected String getRoutingKey() {
            return "account.registered";
        }

        @Override
        protected Class<ConsumerAccountMessage> getEventClass() {
            return ConsumerAccountMessage.class;
        }

        @Override
        protected void handle(ConsumerAccountMessage event) {
            received.add(event);
        }

        List<ConsumerAccountMessage> getReceived() {
            return received;
        }
    }

    static class WildcardAuthConsumer extends AbstractAmqpListener<ConsumerAccountMessage> {

        private final List<ConsumerAccountMessage> received = new ArrayList<>();

        WildcardAuthConsumer(AmqpProperties properties) {
            super(properties);
        }

        @Override
        protected String getTopic() {
            return "eagle_auth_events";
        }

        @Override
        protected String getConsumerGroup() {
            return "sample_wildcard";
        }

        @Override
        protected Class<ConsumerAccountMessage> getEventClass() {
            return ConsumerAccountMessage.class;
        }

        @Override
        protected void handle(ConsumerAccountMessage event) {
            received.add(event);
        }

        List<ConsumerAccountMessage> getReceived() {
            return received;
        }
    }

    static class FailingConsumer extends AbstractAmqpListener<ConsumerAccountMessage> {

        FailingConsumer(AmqpProperties properties) {
            super(properties);
        }

        @Override
        protected String getTopic() {
            return "eagle_auth_events";
        }

        @Override
        protected String getConsumerGroup() {
            return "sample_failing";
        }

        @Override
        protected String getRoutingKey() {
            return "account.*";
        }

        @Override
        protected Class<ConsumerAccountMessage> getEventClass() {
            return ConsumerAccountMessage.class;
        }

        @Override
        protected void handle(ConsumerAccountMessage event) {
            throw new IllegalStateException("simulated failure");
        }
    }

    static class OtherTopicConsumer extends AbstractAmqpListener<ConsumerAccountMessage> {

        private final AtomicInteger count = new AtomicInteger();

        OtherTopicConsumer(AmqpProperties properties) {
            super(properties);
        }

        @Override
        protected String getTopic() {
            return "other_topic";
        }

        @Override
        protected String getConsumerGroup() {
            return "sample_other";
        }

        @Override
        protected Class<ConsumerAccountMessage> getEventClass() {
            return ConsumerAccountMessage.class;
        }

        @Override
        protected void handle(ConsumerAccountMessage event) {
            count.incrementAndGet();
        }

        AtomicInteger getCount() {
            return count;
        }
    }

    static class SampleDlqConsumer extends AbstractDlqListener<ConsumerAccountMessage> {

        private final AtomicInteger count = new AtomicInteger();

        SampleDlqConsumer(AmqpProperties properties) {
            super(properties);
        }

        @Override
        protected String getOriginalTopic() {
            return "eagle_auth_events";
        }

        @Override
        protected String getOriginalConsumerGroup() {
            return "sample_registered";
        }

        @Override
        protected Class<ConsumerAccountMessage> getEventClass() {
            return ConsumerAccountMessage.class;
        }

        @Override
        protected void handleDeadLetter(ConsumerAccountMessage event, int totalAttempts) {
            count.incrementAndGet();
        }

        AtomicInteger getCount() {
            return count;
        }
    }
}
