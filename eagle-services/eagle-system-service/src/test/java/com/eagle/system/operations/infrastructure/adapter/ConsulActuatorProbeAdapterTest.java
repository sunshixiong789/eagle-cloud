package com.eagle.system.operations.infrastructure.adapter;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.client.DefaultServiceInstance;
import org.springframework.cloud.client.discovery.DiscoveryClient;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

@DisplayName("ConsulActuatorProbeAdapter")
class ConsulActuatorProbeAdapterTest {

    @Test
    @DisplayName("服务无实例时状态为 DOWN 且探测指标为空")
    void shouldReportDownWhenNoInstances() {
        DiscoveryClient discoveryClient = mock(DiscoveryClient.class);
        when(discoveryClient.getServices()).thenReturn(List.of("auth"));
        when(discoveryClient.getInstances("auth")).thenReturn(List.of());

        var adapter = new ConsulActuatorProbeAdapter(discoveryClient);
        var statuses = adapter.listServices();

        assertThat(statuses).hasSize(1);
        var status = statuses.getFirst();
        assertThat(status.serviceId()).isEqualTo("auth");
        assertThat(status.status()).isEqualTo("DOWN");
        assertThat(status.healthyCount()).isZero();
        assertThat(status.healthStatus()).isNull();
        assertThat(status.cpuUsage()).isNull();
    }

    @Test
    @DisplayName("服务存在实例时探测 Actuator 指标与健康状态，单个指标失败不影响整体")
    void shouldProbeActuatorMetricsAndHealth() {
        DiscoveryClient discoveryClient = mock(DiscoveryClient.class);
        when(discoveryClient.getServices()).thenReturn(List.of("auth"));
        when(discoveryClient.getInstances("auth")).thenReturn(List.of(
                new DefaultServiceInstance("auth-1", "auth", "localhost", 8081, false,
                        Map.of("spring-doc-name", "认证中心"))));

        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("http://localhost:8081/actuator/metrics/system.cpu.usage"))
                .andRespond(withSuccess("{\"measurements\":[{\"statistic\":\"VALUE\",\"value\":0.42}]}",
                        MediaType.APPLICATION_JSON));
        server.expect(requestTo("http://localhost:8081/actuator/metrics/jvm.memory.used"))
                .andRespond(withServerError());
        server.expect(requestTo("http://localhost:8081/actuator/metrics/jvm.memory.max"))
                .andRespond(withSuccess("{\"measurements\":[{\"statistic\":\"VALUE\",\"value\":4096}]}",
                        MediaType.APPLICATION_JSON));
        server.expect(requestTo("http://localhost:8081/actuator/health"))
                .andRespond(withSuccess("{\"status\":\"UP\"}", MediaType.APPLICATION_JSON));

        var adapter = new ConsulActuatorProbeAdapter(discoveryClient, builder.build());
        var statuses = adapter.listServices();

        server.verify();
        assertThat(statuses).hasSize(1);
        var status = statuses.getFirst();
        assertThat(status.displayName()).isEqualTo("认证中心");
        assertThat(status.status()).isEqualTo("UP");
        assertThat(status.healthStatus()).isEqualTo("UP");
        assertThat(status.cpuUsage()).isEqualTo(0.42);
        assertThat(status.memUsed()).isNull();
        assertThat(status.memMax()).isEqualTo(4096L);
    }
}
