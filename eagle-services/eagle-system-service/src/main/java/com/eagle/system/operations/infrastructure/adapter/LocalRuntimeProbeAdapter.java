package com.eagle.system.operations.infrastructure.adapter;

import com.eagle.system.operations.domain.port.ServiceDiscoveryProbePort;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.health.actuate.endpoint.HealthDescriptor;
import org.springframework.boot.health.actuate.endpoint.HealthEndpoint;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * {@link ServiceDiscoveryProbePort} 的单体本地运行时探测适配器。
 *
 * <p>在无 Consul 部署（{@code eagle.deployment.mode=monolith}）时直接读取本进程
 * {@link HealthEndpoint} 与 {@link MeterRegistry} 指标，为运维监控看板提供本实例运行状态。
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "eagle.deployment", name = "mode", havingValue = "monolith")
public class LocalRuntimeProbeAdapter implements ServiceDiscoveryProbePort {

    private static final String DEFAULT_SERVICE_ID = "eagle-monolith";
    private static final String DISPLAY_NAME = "Eagle Monolith";
    private static final int DEFAULT_PORT = 8080;

    private final Environment environment;
    private final ObjectProvider<MeterRegistry> meterRegistryProvider;
    private final ObjectProvider<HealthEndpoint> healthEndpointProvider;

    public LocalRuntimeProbeAdapter(Environment environment,
                                    ObjectProvider<MeterRegistry> meterRegistryProvider,
                                    ObjectProvider<HealthEndpoint> healthEndpointProvider) {
        this.environment = environment;
        this.meterRegistryProvider = meterRegistryProvider;
        this.healthEndpointProvider = healthEndpointProvider;
    }

    @Override
    public List<ServiceStatusSnapshot> listServices() {
        String serviceId = environment.getProperty("spring.application.name", DEFAULT_SERVICE_ID);
        int port = parsePort(environment.getProperty("server.port"));
        String host = environment.getProperty("server.address", "localhost");
        String instanceId = serviceId + "-local";

        ServiceInstanceSnapshot instance = new ServiceInstanceSnapshot(
                instanceId,
                host,
                port,
                Map.of("deployment", "monolith"));

        String healthStatus = resolveHealthStatus();
        Double cpu = readGauge("system.cpu.usage", false);
        Long memUsed = readGaugeLong("jvm.memory.used");
        Long memMax = readGaugeLong("jvm.memory.max");

        return List.of(new ServiceStatusSnapshot(
                serviceId,
                DISPLAY_NAME,
                "UP",
                healthStatus,
                1,
                List.of(instance),
                cpu,
                memUsed,
                memMax));
    }

    private static int parsePort(@Nullable String rawPort) {
        if (rawPort == null || rawPort.isBlank()) {
            return DEFAULT_PORT;
        }
        try {
            return Integer.parseInt(rawPort.trim());
        } catch (NumberFormatException ex) {
            return DEFAULT_PORT;
        }
    }

    private @Nullable String resolveHealthStatus() {
        HealthEndpoint endpoint = healthEndpointProvider.getIfAvailable();
        if (endpoint == null) {
            return null;
        }
        try {
            HealthDescriptor descriptor = endpoint.health();
            return descriptor != null ? descriptor.getStatus().getCode() : null;
        } catch (RuntimeException ex) {
            log.debug("local health probe failed: {}", ex.getMessage());
            return null;
        }
    }

    private @Nullable Long readGaugeLong(String metricName) {
        Double value = readGauge(metricName, true);
        return value != null ? value.longValue() : null;
    }

    private @Nullable Double readGauge(String metricName, boolean sumMultiple) {
        MeterRegistry registry = meterRegistryProvider.getIfAvailable();
        if (registry == null) {
            return null;
        }
        Collection<Gauge> gauges = registry.find(metricName).gauges();
        if (gauges.isEmpty()) {
            return null;
        }
        if (!sumMultiple) {
            double value = gauges.iterator().next().value();
            return Double.isNaN(value) || value < 0 ? null : value;
        }
        double total = 0.0;
        boolean hasValid = false;
        for (Gauge gauge : gauges) {
            double value = gauge.value();
            if (!Double.isNaN(value) && value >= 0) {
                total += value;
                hasValid = true;
            }
        }
        return hasValid ? total : null;
    }
}
