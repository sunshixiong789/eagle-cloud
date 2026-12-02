package com.eagle.websocket.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * {@link EnableEagleWebSocketCluster} 注解导入的标记配置。
 *
 * <p>仅注册 {@link Marker} Bean，由 {@link WebSocketAutoConfiguration.ClusterDispatcherConfiguration}
 * 在 {@code RedissonAutoConfiguration} 之后按 {@code @ConditionalOnBean} 装配集群消息分发器。
 *
 * @author eagle
 */
@Configuration(proxyBeanMethods = false)
public class WebSocketClusterMarkerConfiguration {

    @Bean
    public Marker webSocketClusterMarker() {
        return new Marker();
    }

    /**
     * WebSocket 集群消息分发启用标记 Bean。
     */
    public static final class Marker {
    }
}
