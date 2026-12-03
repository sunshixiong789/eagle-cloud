package com.eagle.gateway.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springdoc.core.properties.SwaggerUiConfigProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.cloud.client.DefaultServiceInstance;
import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.client.discovery.DiscoveryClient;
import org.springframework.cloud.client.discovery.event.HeartbeatEvent;
import org.springframework.context.ConfigurableApplicationContext;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("GatewayOpenApiConfig 服务发现聚合")
class GatewayOpenApiConfigTest {

    @Test
    @DisplayName("ApplicationReadyEvent 触发全量扫描，按 spring-doc metadata 去重聚合")
    void refreshesOnApplicationReady() {
        DiscoveryClient discoveryClient = mock(DiscoveryClient.class);
        ServiceInstance auth1 = new DefaultServiceInstance(
                "auth-1", "auth", "10.0.0.1", 9090, false,
                Map.of("spring-doc", "auth", "spring-doc-name", "Auth Service"));
        ServiceInstance auth2 = new DefaultServiceInstance(
                "auth-2", "auth", "10.0.0.2", 9090, false,
                Map.of("spring-doc", "auth", "spring-doc-name", "Auth Service"));
        ServiceInstance system = new DefaultServiceInstance(
                "system-1", "system", "10.0.0.3", 8082, false,
                Map.of("spring-doc", "system"));
        ServiceInstance noDoc = new DefaultServiceInstance(
                "gateway-1", "gateway-server", "10.0.0.4", 8080, false,
                Map.of("other", "value"));

        when(discoveryClient.getServices()).thenReturn(List.of("auth", "system", "gateway-server"));
        when(discoveryClient.getInstances("auth")).thenReturn(List.of(auth1, auth2));
        when(discoveryClient.getInstances("system")).thenReturn(List.of(system));
        when(discoveryClient.getInstances("gateway-server")).thenReturn(List.of(noDoc));

        SwaggerUiConfigProperties swaggerProps = new SwaggerUiConfigProperties();
        GatewayOpenApiConfig config = new GatewayOpenApiConfig(discoveryClient, swaggerProps);

        ApplicationReadyEvent readyEvent = new ApplicationReadyEvent(
                mock(SpringApplication.class), new String[0], mock(ConfigurableApplicationContext.class), Duration.ZERO);
        config.onApplicationEvent(readyEvent);

        assertThat(swaggerProps.getUrls()).hasSize(2);
        assertThat(swaggerProps.getUrls())
                .extracting("name", "url", "displayName")
                .containsExactlyInAnyOrder(
                        org.assertj.core.groups.Tuple.tuple("auth", "/v3/api-docs/auth", "Auth Service"),
                        org.assertj.core.groups.Tuple.tuple("system", "/v3/api-docs/system", "System")
                );
    }

    @Test
    @DisplayName("HeartbeatEvent 游标不变时不重复扫描，游标变化时重新刷新")
    void deduplicatesHeartbeatByStateCursor() {
        DiscoveryClient discoveryClient = mock(DiscoveryClient.class);
        when(discoveryClient.getServices()).thenReturn(List.of());
        SwaggerUiConfigProperties swaggerProps = new SwaggerUiConfigProperties();
        GatewayOpenApiConfig config = new GatewayOpenApiConfig(discoveryClient, swaggerProps);

        config.onHeartbeat(new HeartbeatEvent(discoveryClient, 100L));
        config.onHeartbeat(new HeartbeatEvent(discoveryClient, 100L));
        config.onHeartbeat(new HeartbeatEvent(discoveryClient, 101L));

        verify(discoveryClient, times(2)).getServices();
    }
}
