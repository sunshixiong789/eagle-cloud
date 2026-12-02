package com.eagle.websocket.config;

import org.springframework.context.annotation.Import;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 启用基于 Redis Pub/Sub 的 WebSocket 多实例集群消息广播。
 *
 * <p>标注在应用主类或任意 {@code @Configuration} 类上，且项目中存在 {@code RedissonClient}
 * （引入 {@code eagle-redis-starter}）时，将装配 {@code RedisWebSocketMessageDispatcher}
 * 替代默认的单机 {@code LocalWebSocketMessageDispatcher}。
 *
 * <p>集群 Pub/Sub Topic 名称仍可通过 {@code eagle.websocket.cluster.topic} 配置。
 *
 * @author eagle
 * @see WebSocketAutoConfiguration
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@Import(WebSocketClusterMarkerConfiguration.class)
public @interface EnableEagleWebSocketCluster {
}
