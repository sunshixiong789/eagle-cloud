package com.eagle.system.operations.infrastructure.adapter;

import com.eagle.system.operations.domain.port.ServiceDiscoveryProbePort;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.client.discovery.DiscoveryClient;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;

/**
 * 基于 {@link DiscoveryClient} 与短超时 {@link RestClient} 的服务发现与 Actuator 探测适配器。
 *
 * <p>使用 Java 25 虚拟线程执行器并行探测各服务首实例，避免慢节点串行阻塞或占用 ForkJoinPool。</p>
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "eagle.deployment", name = "mode", havingValue = "microservice", matchIfMissing = true)
class ConsulActuatorProbeAdapter implements ServiceDiscoveryProbePort {

    private final DiscoveryClient discoveryClient;
    private final RestClient actuatorClient;

    @Autowired
    ConsulActuatorProbeAdapter(DiscoveryClient discoveryClient) {
        this(discoveryClient, RestClient.builder().requestFactory(actuatorRequestFactory()).build());
    }

    ConsulActuatorProbeAdapter(DiscoveryClient discoveryClient, RestClient actuatorClient) {
        this.discoveryClient = discoveryClient;
        this.actuatorClient = actuatorClient;
    }

    private static SimpleClientHttpRequestFactory actuatorRequestFactory() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(2));
        factory.setReadTimeout(Duration.ofSeconds(3));
        return factory;
    }

    @Override
    public List<ServiceStatusSnapshot> listServices() {
        List<String> services = discoveryClient.getServices();
        if (services.isEmpty()) {
            return List.of();
        }
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<CompletableFuture<ServiceStatusSnapshot>> futures = services.stream()
                    .map(serviceId -> CompletableFuture.supplyAsync(() -> buildServiceStatus(serviceId), executor))
                    .toList();
            return futures.stream().map(CompletableFuture::join).toList();
        }
    }

    private ServiceStatusSnapshot buildServiceStatus(String serviceId) {
        List<ServiceInstance> instances = discoveryClient.getInstances(serviceId);
        List<ServiceInstanceSnapshot> infos = instances.stream()
                .map(inst -> new ServiceInstanceSnapshot(
                        inst.getInstanceId(),
                        inst.getHost(),
                        inst.getPort(),
                        inst.getMetadata() != null ? inst.getMetadata() : Map.of()))
                .toList();

        String displayName = infos.isEmpty() ? serviceId
                : infos.getFirst().metadata().getOrDefault("spring-doc-name", serviceId);

        String baseUrl = instances.isEmpty() ? null : instances.getFirst().getUri().toString();

        Double cpu = null;
        Long memUsed = null;
        Long memMax = null;
        String healthStatus = null;

        if (baseUrl != null) {
            cpu = fetchMetricValue(baseUrl, "system.cpu.usage");
            memUsed = fetchMetricLong(baseUrl, "jvm.memory.used");
            memMax = fetchMetricLong(baseUrl, "jvm.memory.max");
            healthStatus = fetchHealthStatus(baseUrl);
        }

        return new ServiceStatusSnapshot(
                serviceId,
                displayName,
                infos.isEmpty() ? "DOWN" : "UP",
                healthStatus,
                infos.size(),
                infos,
                cpu,
                memUsed,
                memMax);
    }

    private @Nullable Double fetchMetricValue(String baseUrl, String metricName) {
        try {
            Map<?, ?> resp = actuatorClient.get()
                    .uri(baseUrl + "/actuator/metrics/" + metricName)
                    .retrieve()
                    .body(Map.class);
            if (resp == null) {
                return null;
            }
            Object rawMeasurements = resp.get("measurements");
            if (!(rawMeasurements instanceof List<?> measurements)) {
                return null;
            }
            for (Object entry : measurements) {
                if (entry instanceof Map<?, ?> m
                        && "VALUE".equals(m.get("statistic"))
                        && m.get("value") instanceof Number num) {
                    return num.doubleValue();
                }
            }
            return null;
        } catch (Exception e) {
            log.debug("actuator metric probe failed [{}/{}]: {}", baseUrl, metricName, e.getMessage());
            return null;
        }
    }

    private @Nullable Long fetchMetricLong(String baseUrl, String metricName) {
        Double val = fetchMetricValue(baseUrl, metricName);
        return val != null ? val.longValue() : null;
    }

    private @Nullable String fetchHealthStatus(String baseUrl) {
        try {
            Map<?, ?> resp = actuatorClient.get()
                    .uri(baseUrl + "/actuator/health")
                    .retrieve()
                    .body(Map.class);
            if (resp == null) {
                return null;
            }
            return resp.get("status") instanceof String status ? status : null;
        } catch (Exception e) {
            log.debug("actuator health probe failed [{}]: {}", baseUrl, e.getMessage());
            return null;
        }
    }
}
