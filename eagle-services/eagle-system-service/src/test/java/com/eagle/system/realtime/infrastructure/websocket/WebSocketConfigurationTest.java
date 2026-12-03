package com.eagle.system.realtime.infrastructure.websocket;

import com.eagle.resource.server.config.EagleJwtAuthenticationConverter;
import com.eagle.system.message.domain.port.RealtimePushPort;
import com.eagle.system.realtime.domain.port.ChatPushPort;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.redisson.api.RTopic;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.messaging.simp.broker.SimpleBrokerMessageHandler;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.web.servlet.handler.AbstractUrlHandlerMapping;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class WebSocketConfigurationTest {

    private final WebApplicationContextRunner contextRunner = new WebApplicationContextRunner()
            .withUserConfiguration(WebSocketConfiguration.class, JwtWebSocketChannelInterceptor.class)
            .withBean(JwtDecoder.class, () -> mock(JwtDecoder.class))
            .withBean(EagleJwtAuthenticationConverter.class, () -> mock(EagleJwtAuthenticationConverter.class))
            .withBean(MeterRegistry.class, SimpleMeterRegistry::new)
            .withBean(ObjectMapper.class, ObjectMapper::new)
            .withPropertyValues("eagle.websocket.endpoint=/ws-stomp", "eagle.websocket.app-prefix=/message");

    @Test
    void registersExistingSockJsEndpointAndUserQueue() {
        contextRunner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean("stompWebSocketHandlerMapping", AbstractUrlHandlerMapping.class)
                    .getHandlerMap()).containsKeys("/ws-stomp", "/ws-stomp/**");
            assertThat(context.getBean(SimpleBrokerMessageHandler.class).getDestinationPrefixes())
                    .contains("/topic", "/queue");
            assertThat(context.getBean(WebSocketMessageDispatcher.class))
                    .isInstanceOf(LocalWebSocketMessageDispatcher.class);
            assertThat(context.getBean(ChatPushPort.class)).isSameAs(context.getBean(RealtimePushPort.class));
        });
    }

    @Test
    void usesRedisClusterDispatcherWhenRedissonIsAvailable() {
        RedissonClient redisson = mock(RedissonClient.class);
        when(redisson.getTopic("eagle:ws:cluster", StringCodec.INSTANCE)).thenReturn(mock(RTopic.class));

        contextRunner.withBean(RedissonClient.class, () -> redisson).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(WebSocketMessageDispatcher.class))
                    .isInstanceOf(RedisWebSocketMessageDispatcher.class);
        });
    }
}
