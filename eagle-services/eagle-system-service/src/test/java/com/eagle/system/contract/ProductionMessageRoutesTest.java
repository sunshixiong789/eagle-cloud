package com.eagle.system.contract;

import com.eagle.amqp.listener.AbstractAmqpListener;
import com.eagle.amqp.listener.AbstractDlqListener;
import com.eagle.amqp.properties.AmqpProperties;
import com.eagle.common.alert.AlertService;
import com.eagle.system.EagleSystemApplication;
import com.eagle.system.base.domain.port.DeadLetterStore;
import com.eagle.system.log.application.event.AuthLoginMessage;
import com.eagle.system.log.application.service.SystemLogApplicationService;
import com.eagle.system.message.application.event.SendUserMessageMessage;
import com.eagle.system.message.application.service.SendMessageApplicationService;
import com.eagle.system.userrole.application.event.AccountDeletedMessage;
import com.eagle.system.userrole.application.event.AccountRegisteredMessage;
import com.eagle.system.userrole.application.service.AccountEventApplicationService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.ClassPathBeanDefinitionScanner;
import org.springframework.core.type.filter.AssignableTypeFilter;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/** 沿用 Spring 的组件发现和条件判定，不手工注册任何监听器，也不启动 Broker。 */
class ProductionMessageRoutesTest {
    private record Route(String name, Class<?> message, String exchange, String key, String group) {}

    private static final List<Route> ROUTES = List.of(
            new Route("AccountRegistered", AccountRegisteredMessage.class, "eagle_auth_events",
                    "account.registered", "system_account_registered"),
            new Route("ProfileRegistration", AccountRegisteredMessage.class, "eagle_system_profiles",
                    "account.registered", "system_account_registered"),
            new Route("AccountDeleted", AccountDeletedMessage.class, "eagle_auth_events",
                    "account.deleted", "system_account_deleted"),
            new Route("AuthLogin", AuthLoginMessage.class, "eagle_auth_events", "auth.login", "system_auth_login"),
            new Route("SendUserMessage", SendUserMessageMessage.class, "user_message_send", "#", "system_user_message_send"));

    @Test
    @DisplayName("生产配置必须装配全部主消费者和死信监听器且实际消息类型与绑定一致")
    void shouldBindEveryRegisteredRouteWhenProductionProfileIsActive() {
        try (var context = new AnnotationConfigApplicationContext()) {
            context.getEnvironment().setActiveProfiles("prod");
            context.registerBean(AmqpProperties.class, () -> {
                var settings = new AmqpProperties();
                settings.setExchangePrefix("prod_");
                return settings;
            });
            context.registerBean(ObjectMapper.class, () -> JsonMapper.builder().build());
            for (var type : List.of(AlertService.class, DeadLetterStore.class, JdbcTemplate.class,
                    SystemLogApplicationService.class, AccountEventApplicationService.class,
                    SendMessageApplicationService.class)) {
                registerStub(context, type);
            }
            var scanner = new ClassPathBeanDefinitionScanner(context);
            var listenerType = new AssignableTypeFilter(AbstractAmqpListener.class);
            scanner.addExcludeFilter((metadata, factory) -> !listenerType.match(metadata, factory));
            scanner.scan(EagleSystemApplication.class.getPackageName());
            context.refresh();

            var listeners = context.getBeansOfType(AbstractAmqpListener.class);
            var names = new ArrayList<String>();
            for (Route route : ROUTES) {
                names.add(route.name() + "Consumer");
                names.add(route.name() + "DlqListener");
            }
            assertThat(listeners.values()).extracting(bean -> bean.getClass().getSimpleName())
                    .containsExactlyInAnyOrderElementsOf(names);
            for (Route route : ROUTES) {
                String exchange = "prod_" + route.exchange();
                String queue = exchange + "." + route.group();
                var consumer = listeners.values().stream()
                        .filter(it -> it.getClass().getSimpleName().equals(route.name() + "Consumer"))
                        .findFirst().orElseThrow();
                assertThat(consumer.resolveEventClass()).isEqualTo(route.message());
                assertThat(consumer.resolveExchangeName()).isEqualTo(exchange);
                assertThat(consumer.resolveQueueName()).isEqualTo(queue);
                assertThat(consumer.resolveRoutingKey()).isEqualTo(route.key());
                var dead = (AbstractDlqListener<?>) listeners.values().stream()
                        .filter(it -> it.getClass().getSimpleName().equals(route.name() + "DlqListener"))
                        .findFirst().orElseThrow();
                assertThat(dead.resolveEventClass()).isEqualTo(route.message());
                assertThat(dead.resolveExchangeName()).isEqualTo(exchange);
                assertThat(dead.resolveDlqName()).isEqualTo(queue + ".dlq");
            }
        }
    }

    private static <T> void registerStub(AnnotationConfigApplicationContext context, Class<T> type) {
        context.registerBean(type, () -> mock(type));
    }
}
