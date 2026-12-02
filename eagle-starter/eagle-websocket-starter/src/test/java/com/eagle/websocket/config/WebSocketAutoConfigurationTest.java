package com.eagle.websocket.config;

import com.eagle.websocket.session.LocalWebSocketMessageDispatcher;
import com.eagle.websocket.session.RedisWebSocketMessageDispatcher;
import com.eagle.websocket.session.WebSocketMessageDispatcher;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.redisson.api.RTopic;
import org.redisson.api.RedissonClient;
import org.redisson.client.codec.StringCodec;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/**
 * {@link WebSocketAutoConfiguration} 集群与单机分发器装配测试。
 */
@DisplayName("WebSocketAutoConfiguration")
class WebSocketAutoConfigurationTest {

    private final WebApplicationContextRunner contextRunner = new WebApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(WebSocketAutoConfiguration.class))
            .withBean(MeterRegistry.class, SimpleMeterRegistry::new)
            .withBean(ObjectMapper.class, ObjectMapper::new);

    @Test
    @DisplayName("未标注 @EnableEagleWebSocketCluster 时即使存在 RedissonClient 也默认装配 LocalWebSocketMessageDispatcher")
    void shouldUseLocalDispatcherByDefault() {
        RedissonClient redissonClient = Mockito.mock(RedissonClient.class);

        contextRunner
                .withBean(RedissonClient.class, () -> redissonClient)
                .run(context -> {
                    assertThat(context).hasSingleBean(WebSocketMessageDispatcher.class);
                    assertThat(context).hasSingleBean(LocalWebSocketMessageDispatcher.class);
                    assertThat(context).doesNotHaveBean(RedisWebSocketMessageDispatcher.class);
                });
    }

    @Test
    @DisplayName("标注 @EnableEagleWebSocketCluster 且存在 RedissonClient 时装配 RedisWebSocketMessageDispatcher")
    void shouldUseRedisDispatcherWhenClusterEnabled() {
        RedissonClient redissonClient = Mockito.mock(RedissonClient.class);
        RTopic topic = Mockito.mock(RTopic.class);
        when(redissonClient.getTopic(anyString(), any(StringCodec.class))).thenReturn(topic);

        contextRunner
                .withBean(RedissonClient.class, () -> redissonClient)
                .withUserConfiguration(EnableClusterConfig.class)
                .run(context -> {
                    assertThat(context).hasSingleBean(WebSocketMessageDispatcher.class);
                    assertThat(context).hasSingleBean(RedisWebSocketMessageDispatcher.class);
                    assertThat(context).doesNotHaveBean(LocalWebSocketMessageDispatcher.class);
                });
    }

    @Test
    @DisplayName("标注 @EnableEagleWebSocketCluster 但无 RedissonClient 时降级装配 LocalWebSocketMessageDispatcher")
    void shouldFallbackToLocalDispatcherWithoutRedissonWhenClusterAnnotationPresent() {
        contextRunner
                .withUserConfiguration(EnableClusterConfig.class)
                .run(context -> {
                    assertThat(context).hasSingleBean(WebSocketMessageDispatcher.class);
                    assertThat(context).hasSingleBean(LocalWebSocketMessageDispatcher.class);
                    assertThat(context).doesNotHaveBean(RedisWebSocketMessageDispatcher.class);
                });
    }

    @Configuration(proxyBeanMethods = false)
    @EnableEagleWebSocketCluster
    static class EnableClusterConfig {
    }
}
