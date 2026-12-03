package com.eagle.common.loadbalancer;

import com.eagle.common.pressuretest.PressureTestContext;
import org.jspecify.annotations.Nullable;
import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.client.loadbalancer.DefaultRequest;
import org.springframework.cloud.client.loadbalancer.Request;
import org.springframework.cloud.client.loadbalancer.RequestData;
import org.springframework.cloud.client.loadbalancer.RequestDataContext;
import org.springframework.cloud.loadbalancer.core.DelegatingServiceInstanceListSupplier;
import org.springframework.cloud.loadbalancer.core.ServiceInstanceListSupplier;
import org.springframework.http.HttpHeaders;
import reactor.core.publisher.Flux;

import java.util.List;

/**
 * 基于请求头 {@code X-Eagle-Gray} 与实例元数据 {@code metadata.gray} 的全链路灰度实例选择器。
 *
 * <p>路由策略：
 * <ul>
 *   <li>请求携带有效灰度标签时：优先路由到 {@code metadata.gray} 匹配该标签的实例；
 *       若无匹配灰度实例，则降级回基线实例（未配置 {@code metadata.gray}）；若仍为空则回退全量实例。</li>
 *   <li>未携带灰度标签（正常流量）时：严格路由到基线实例，隔离灰度节点；
 *       仅当全集群无基线实例时才兜底返回全量实例。</li>
 * </ul>
 *
 * @author eagle
 */
public class GrayRoutingServiceInstanceListSupplier extends DelegatingServiceInstanceListSupplier {

    public GrayRoutingServiceInstanceListSupplier(ServiceInstanceListSupplier delegate) {
        super(delegate);
    }

    @Override
    public Flux<List<ServiceInstance>> get() {
        return get(new DefaultRequest<>());
    }

    @Override
    @SuppressWarnings("rawtypes")
    public Flux<List<ServiceInstance>> get(Request request) {
        String requestedTag = resolveRequestedGrayTag(request);
        return getDelegate().get(request).map(instances -> selectInstances(instances, requestedTag));
    }

    private static List<ServiceInstance> selectInstances(List<ServiceInstance> instances,
                                                         @Nullable String requestedTag) {
        if (instances.isEmpty()) {
            return instances;
        }
        if (requestedTag != null) {
            List<ServiceInstance> grayMatches = instances.stream()
                    .filter(inst -> requestedTag.equalsIgnoreCase(instanceGrayTag(inst)))
                    .toList();
            if (!grayMatches.isEmpty()) {
                return grayMatches;
            }
        }
        List<ServiceInstance> baseline = instances.stream()
                .filter(inst -> instanceGrayTag(inst) == null)
                .toList();
        return baseline.isEmpty() ? instances : baseline;
    }

    private static @Nullable String resolveRequestedGrayTag(Request<?> request) {
        Object context = request.getContext();
        if (context instanceof RequestDataContext dataContext) {
            RequestData clientRequest = dataContext.getClientRequest();
            if (clientRequest != null) {
                HttpHeaders headers = clientRequest.getHeaders();
                if (headers != null) {
                    String headerVal = headers.getFirst(PressureTestContext.PRESSURE_TEST_HEADER);
                    String normalized = normalizeTag(headerVal);
                    if (normalized != null) {
                        return normalized;
                    }
                }
            }
        }
        return normalizeTag(PressureTestContext.getGrayTag());
    }

    private static @Nullable String instanceGrayTag(ServiceInstance instance) {
        if (instance.getMetadata() == null) {
            return null;
        }
        return normalizeTag(instance.getMetadata().get(PressureTestContext.METADATA_GRAY_KEY));
    }

    private static @Nullable String normalizeTag(@Nullable String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty() || "false".equalsIgnoreCase(trimmed)) {
            return null;
        }
        return trimmed;
    }
}
