package com.eagle.system.operations.infrastructure.adapter;

import com.eagle.system.operations.domain.port.ServiceDiscoveryProbePort.ServiceStatusSnapshot;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.health.actuate.endpoint.HealthEndpoint;
import org.springframework.boot.health.autoconfigure.actuate.endpoint.HealthEndpointAutoConfiguration;
import org.springframework.boot.health.autoconfigure.registry.HealthContributorRegistryAutoConfiguration;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.mock.env.MockEnvironment;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class LocalRuntimeProbeAdapterTest {

    @Test
    @DisplayName("monolith 模式应从本地 HealthEndpoint 与 MeterRegistry 采集运行时快照")
    @SuppressWarnings("unchecked")
    void shouldProbeLocalRuntimeWithoutConsul() {
        MockEnvironment env = new MockEnvironment()
                .withProperty("spring.application.name", "eagle-monolith")
                .withProperty("server.port", "8080");

        SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();
        Gauge.builder("system.cpu.usage", () -> 0.25).register(meterRegistry);
        Gauge.builder("jvm.memory.used", () -> 1000.0).tag("area", "heap").register(meterRegistry);
        Gauge.builder("jvm.memory.used", () -> 500.0).tag("area", "nonheap").register(meterRegistry);
        Gauge.builder("jvm.memory.max", () -> 4000.0).tag("area", "heap").register(meterRegistry);

        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        HealthContributorRegistryAutoConfiguration.class,
                        HealthEndpointAutoConfiguration.class))
                .withBean("appHealthIndicator", HealthIndicator.class, () -> () -> Health.up().build())
                .run(ctx -> {
                    HealthEndpoint healthEndpoint = ctx.getBean(HealthEndpoint.class);

                    ObjectProvider<MeterRegistry> meterProvider = mock(ObjectProvider.class);
                    when(meterProvider.getIfAvailable()).thenReturn(meterRegistry);
                    ObjectProvider<HealthEndpoint> healthProvider = mock(ObjectProvider.class);
                    when(healthProvider.getIfAvailable()).thenReturn(healthEndpoint);

                    LocalRuntimeProbeAdapter adapter = new LocalRuntimeProbeAdapter(env, meterProvider, healthProvider);
                    List<ServiceStatusSnapshot> services = adapter.listServices();

                    assertThat(services).hasSize(1);
                    ServiceStatusSnapshot snapshot = services.getFirst();
                    assertThat(snapshot.serviceId()).isEqualTo("eagle-monolith");
                    assertThat(snapshot.status()).isEqualTo("UP");
                    assertThat(snapshot.healthStatus()).isEqualTo("UP");
                    assertThat(snapshot.healthyCount()).isEqualTo(1);
                    assertThat(snapshot.instances()).hasSize(1);
                    assertThat(snapshot.instances().getFirst().port()).isEqualTo(8080);
                    assertThat(snapshot.cpuUsage()).isEqualTo(0.25);
                    assertThat(snapshot.memUsed()).isEqualTo(1500L);
                    assertThat(snapshot.memMax()).isEqualTo(4000L);
                });
    }

    @Test
    @DisplayName("缺少可选指标与非法端口配置时应安全降级")
    @SuppressWarnings("unchecked")
    void shouldFallbackGracefullyWhenMetersMissingOrPortInvalid() {
        MockEnvironment env = new MockEnvironment()
                .withProperty("server.port", "not-a-port");

        ObjectProvider<MeterRegistry> emptyMeters = mock(ObjectProvider.class);
        ObjectProvider<HealthEndpoint> failingHealth = mock(ObjectProvider.class);
        HealthEndpoint brokenEndpoint = mock(HealthEndpoint.class);
        when(brokenEndpoint.health()).thenThrow(new IllegalStateException("health down"));
        when(failingHealth.getIfAvailable()).thenReturn(brokenEndpoint);

        LocalRuntimeProbeAdapter adapter = new LocalRuntimeProbeAdapter(env, emptyMeters, failingHealth);
        List<ServiceStatusSnapshot> services = adapter.listServices();

        assertThat(services).hasSize(1);
        ServiceStatusSnapshot snapshot = services.getFirst();
        assertThat(snapshot.serviceId()).isEqualTo("eagle-monolith");
        assertThat(snapshot.healthStatus()).isNull();
        assertThat(snapshot.instances().getFirst().port()).isEqualTo(8080);
        assertThat(snapshot.cpuUsage()).isNull();
        assertThat(snapshot.memUsed()).isNull();
        assertThat(snapshot.memMax()).isNull();
    }
}
