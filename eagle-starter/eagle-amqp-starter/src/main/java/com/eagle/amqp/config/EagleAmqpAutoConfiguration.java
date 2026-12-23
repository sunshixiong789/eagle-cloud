package com.eagle.amqp.config;

import org.springframework.amqp.rabbit.listener.RabbitListenerEndpointRegistry;
import com.eagle.common.alert.AlertService;
import com.eagle.amqp.support.MalformedMessageStore;
import com.eagle.amqp.support.DeadLetterQuarantine;
import com.eagle.amqp.listener.AbstractAmqpListener;
import com.eagle.amqp.properties.AmqpProperties;
import com.eagle.amqp.publisher.DomainEventPublisher;
import com.eagle.amqp.publisher.InMemoryDomainEventPublisher;
import com.eagle.amqp.publisher.RabbitDomainEventPublisher;
import com.eagle.amqp.support.AmqpMessageDispatcher;
import com.eagle.amqp.support.EagleAmqpRetry;
import com.eagle.amqp.support.EagleRepublishRecoverer;
import com.eagle.amqp.support.PublishConfirmLogger;
import com.eagle.amqp.support.UnroutableMessageLogger;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.listener.RabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.retry.MessageRecoverer;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.rabbitmq.autoconfigure.RabbitListenerRetrySettingsCustomizer;
import org.springframework.boot.rabbitmq.autoconfigure.RabbitProperties;
import org.springframework.boot.rabbitmq.autoconfigure.RabbitTemplateCustomizer;
import org.springframework.boot.rabbitmq.autoconfigure.SimpleRabbitListenerContainerFactoryConfigurer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.ObjectMapper;

/**
 * AMQP 消息自动配置。
 *
 * <p>支持两种传输后端（{@code eagle.amqp.transport}）：
 * <ul>
 *   <li>{@code rabbitmq}（默认）：基于 RabbitMQ Broker 异步收发，监听容器参数全部由 Boot 的
 *       {@code spring.rabbitmq.*} 驱动，本类通过 customizer / configurer 扩展点接入。</li>
 *   <li>{@code in-memory}：单体聚合模式下的进程内同步 JSON 路由分发，不注册 {@link RabbitAdmin}
 *       或 {@link AmqpListenerRegistrar}，彻底解除对 RabbitMQ Broker 的运行时依赖。</li>
 * </ul>
 *
 * @author eagle
 */
@AutoConfiguration
@EnableConfigurationProperties(AmqpProperties.class)
public class EagleAmqpAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public AmqpMessageDispatcher amqpMessageDispatcher(ObjectMapper objectMapper,
            ObjectProvider<MalformedMessageStore> stores, ObjectProvider<AlertService> alerts,
            ObjectProvider<RabbitListenerEndpointRegistry> registries) {
        return new AmqpMessageDispatcher(objectMapper, new DeadLetterQuarantine(
                (id, queue, payload) -> stores.getObject().save(id, queue, payload),
                alerts.getIfAvailable(), queue -> {
                    var container = registries.getObject().getListenerContainer(queue);
                    if (container == null) {
                        throw new IllegalStateException("no listener for dead letter queue");
                    }
                    container.stop(() -> {});
                }));
    }

    /**
     * 进程内事件分发装配（{@code eagle.amqp.transport=in-memory}）。
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(prefix = "eagle.amqp", name = "transport", havingValue = "in-memory")
    static class InMemoryTransportConfiguration {

        @Bean
        @ConditionalOnMissingBean
        public DomainEventPublisher domainEventPublisher(
                ObjectProvider<AbstractAmqpListener<?>> listeners,
                AmqpProperties properties,
                ObjectMapper objectMapper,
                AmqpMessageDispatcher dispatcher) {
            return new InMemoryDomainEventPublisher(listeners, properties, objectMapper, dispatcher);
        }
    }

    /**
     * RabbitMQ 传输后端装配（默认启用）。
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(RabbitTemplate.class)
    @ConditionalOnProperty(prefix = "eagle.amqp", name = "transport", havingValue = "rabbitmq", matchIfMissing = true)
    static class RabbitTransportConfiguration {

        @Bean
        @ConditionalOnMissingBean
        public RabbitAdmin eagleRabbitAdmin(ConnectionFactory connectionFactory) {
            return new RabbitAdmin(connectionFactory);
        }

        /**
         * 让自动配置的 {@link RabbitTemplate} 开启 mandatory 并挂上两个回调。
         *
         * @return template customizer
         */
        @Bean
        @ConditionalOnMissingBean(name = "eaglePublishReliabilityCustomizer")
        public RabbitTemplateCustomizer eaglePublishReliabilityCustomizer() {
            UnroutableMessageLogger returnsCallback = new UnroutableMessageLogger();
            PublishConfirmLogger confirmCallback = new PublishConfirmLogger();
            return template -> {
                template.setMandatory(true);
                template.setReturnsCallback(returnsCallback);
                template.setConfirmCallback(confirmCallback);
            };
        }

        /**
         * 重试耗尽后的落点。
         *
         * @param rabbitTemplate     投递用 template
         * @param rabbitProperties   Boot 的 rabbit 配置，用于读取重试次数
         * @param amqpProperties     Eagle AMQP 配置
         * @param applicationContext Spring 上下文
         * @return recoverer
         */
        @Bean
        @ConditionalOnMissingBean
        public MessageRecoverer eagleMessageRecoverer(RabbitTemplate rabbitTemplate,
                                                      RabbitProperties rabbitProperties,
                                                      AmqpProperties amqpProperties,
                                                      ConfigurableApplicationContext applicationContext) {
            long maxRetries = rabbitProperties.getListener().getSimple().getRetry().getMaxRetries();
            EagleRepublishRecoverer recoverer = new EagleRepublishRecoverer(
                    rabbitTemplate, maxRetries, applicationContext);
            recoverer.applyConfirmTimeout(amqpProperties.getPublisherConfirmTimeout());
            return recoverer;
        }

        /**
         * 坏报文和强制回队不走进退避。Boot 会收集全部 {@link RabbitListenerRetrySettingsCustomizer}
         * 装进 retry policy。
         */
        @Bean
        @ConditionalOnMissingBean(name = "eagleAmqpRetrySettingsCustomizer")
        public RabbitListenerRetrySettingsCustomizer eagleAmqpRetrySettingsCustomizer() {
            return settings -> settings.setExceptionPredicate(EagleAmqpRetry::shouldRetry);
        }

        /**
         * 主消费者用的容器工厂：Boot 配置 + 一个安全默认（{@code defaultRequeueRejected=false}）。
         *
         * @param configurer        Boot 的工厂配置器（已带上 recoverer 与 retry 设置）
         * @param connectionFactory 连接工厂
         * @return 容器工厂
         */
        @Bean
        @ConditionalOnMissingBean(name = "eagleAmqpListenerContainerFactory")
        public SimpleRabbitListenerContainerFactory eagleAmqpListenerContainerFactory(
                SimpleRabbitListenerContainerFactoryConfigurer configurer,
                ConnectionFactory connectionFactory) {
            SimpleRabbitListenerContainerFactory factory = new SimpleRabbitListenerContainerFactory();
            factory.setDefaultRequeueRejected(false);
            configurer.configure(factory, connectionFactory);
            return factory;
        }

        /**
         * DLQ 消费者用的容器工厂：与主工厂同源，但清掉 retry advice。
         *
         * @param configurer        Boot 的工厂配置器
         * @param connectionFactory 连接工厂
         * @return 容器工厂
         */
        @Bean
        @ConditionalOnMissingBean(name = "eagleAmqpDlqListenerContainerFactory")
        public SimpleRabbitListenerContainerFactory eagleAmqpDlqListenerContainerFactory(
                SimpleRabbitListenerContainerFactoryConfigurer configurer,
                ConnectionFactory connectionFactory) {
            SimpleRabbitListenerContainerFactory factory = new SimpleRabbitListenerContainerFactory();
            factory.setDefaultRequeueRejected(false);
            configurer.configure(factory, connectionFactory);
            factory.setAdviceChain();
            factory.setPrefetchCount(1);
            return factory;
        }

        @Bean
        @ConditionalOnMissingBean
        public DomainEventPublisher domainEventPublisher(RabbitTemplate rabbitTemplate,
                                                         RabbitAdmin eagleRabbitAdmin,
                                                         ConnectionFactory connectionFactory,
                                                         AmqpProperties properties,
                                                         ObjectMapper objectMapper) {
            return new RabbitDomainEventPublisher(
                    rabbitTemplate, eagleRabbitAdmin, connectionFactory, properties, objectMapper);
        }

        @Bean
        @ConditionalOnMissingBean
        public AmqpListenerRegistrar amqpListenerRegistrar(
                ObjectProvider<AbstractAmqpListener<?>> listeners,
                RabbitAdmin eagleRabbitAdmin,
                AmqpMessageDispatcher dispatcher,
                RabbitListenerContainerFactory<?> eagleAmqpListenerContainerFactory,
                RabbitListenerContainerFactory<?> eagleAmqpDlqListenerContainerFactory,
                ObjectProvider<MalformedMessageStore> malformedMessageStores) {
            return new AmqpListenerRegistrar(listeners, eagleRabbitAdmin, dispatcher,
                    eagleAmqpListenerContainerFactory, eagleAmqpDlqListenerContainerFactory,
                    malformedMessageStores);
        }
    }
}
