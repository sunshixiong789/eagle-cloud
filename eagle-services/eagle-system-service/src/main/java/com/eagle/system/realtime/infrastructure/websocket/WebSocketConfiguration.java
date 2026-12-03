package com.eagle.system.realtime.infrastructure.websocket;

import io.micrometer.core.instrument.MeterRegistry;
import lombok.RequiredArgsConstructor;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;
import tools.jackson.databind.ObjectMapper;

@Configuration(proxyBeanMethods = false)
@EnableWebSocketMessageBroker
@EnableConfigurationProperties(WebSocketProperties.class)
@RequiredArgsConstructor
class WebSocketConfiguration implements WebSocketMessageBrokerConfigurer {

    static final String QUEUE_PREFIX = "/queue";

    private final WebSocketProperties properties;
    private final JwtWebSocketChannelInterceptor channelInterceptor;

    @Override
    public void configureMessageBroker(MessageBrokerRegistry registry) {
        // Spring 将 /user 下的私信订阅解析为会话级 /queue 目的地。
        registry.enableSimpleBroker(properties.getTopicPrefix(), QUEUE_PREFIX);
        registry.setApplicationDestinationPrefixes(properties.getAppPrefix());
        registry.setUserDestinationPrefix(properties.getUserPrefix());
    }

    @Override
    public void configureClientInboundChannel(ChannelRegistration registration) {
        registration.interceptors(channelInterceptor);
    }

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        String[] allowedOrigins = properties.getAllowedOrigins().toArray(String[]::new);
        // 同时暴露原生 WebSocket（如 /ws-stomp，供网关 WebSocket 透传代理直接握手）与 SockJS 降级端点（/ws-stomp/**）
        registry.addEndpoint(properties.getEndpoint())
                .setAllowedOriginPatterns(allowedOrigins);
        registry.addEndpoint(properties.getEndpoint())
                .setAllowedOriginPatterns(allowedOrigins)
                // SockJS 降级支持（兼容不支持 WebSocket 的浏览器）
                .withSockJS();
    }

    @Bean
    WebSocketMessageDispatcher webSocketMessageDispatcher(ObjectProvider<RedissonClient> redisson,
            SimpMessagingTemplate template, ObjectMapper mapper) {
        RedissonClient client = redisson.getIfAvailable();
        if (client == null) {
            return new LocalWebSocketMessageDispatcher(template);
        }
        return new RedisWebSocketMessageDispatcher(client, template, mapper, properties);
    }

    @Bean
    WebSocketMetrics webSocketMetrics(MeterRegistry meterRegistry) {
        return new WebSocketMetrics(meterRegistry);
    }

    @Bean
    WebSocketEventListener webSocketEventListener(WebSocketMetrics metrics) {
        return new WebSocketEventListener(metrics);
    }

    @Bean
    WebSocketSessionManager webSocketSessionManager(WebSocketMessageDispatcher dispatcher,
            SimpMessagingTemplate template, WebSocketMetrics metrics) {
        return new WebSocketSessionManager(dispatcher, template, metrics);
    }
}
