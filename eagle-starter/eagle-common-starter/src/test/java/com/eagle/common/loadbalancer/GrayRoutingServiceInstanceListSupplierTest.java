package com.eagle.common.loadbalancer;

import com.eagle.common.pressuretest.PressureTestContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.client.DefaultServiceInstance;
import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.client.loadbalancer.DefaultRequest;
import org.springframework.cloud.client.loadbalancer.RequestData;
import org.springframework.cloud.client.loadbalancer.RequestDataContext;
import org.springframework.cloud.loadbalancer.core.ServiceInstanceListSupplier;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import reactor.core.publisher.Flux;

import java.net.URI;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link GrayRoutingServiceInstanceListSupplier} 单元测试。
 */
@DisplayName("GrayRoutingServiceInstanceListSupplier")
class GrayRoutingServiceInstanceListSupplierTest {

    private static final ServiceInstance BASELINE_1 = instance("base-1", Map.of());
    private static final ServiceInstance BASELINE_BLANK = instance("base-2", Map.of("gray", " "));
    private static final ServiceInstance CANARY_1 = instance("canary-1", Map.of("gray", "canary"));
    private static final ServiceInstance V2_1 = instance("v2-1", Map.of("gray", "v2"));

    @AfterEach
    void tearDown() {
        PressureTestContext.clear();
    }

    @Test
    @DisplayName("请求头 X-Eagle-Gray 命中灰度实例")
    void routesToMatchingCanaryInstancesFromHeader() {
        var supplier = supplierOf(List.of(BASELINE_1, CANARY_1, V2_1));
        var selected = supplier.get(requestWithHeader("canary")).blockFirst();
        assertThat(selected).containsExactly(CANARY_1);
    }

    @Test
    @DisplayName("请求头无匹配灰度实例时降级回基线实例")
    void fallsBackToBaselineWhenRequestedCanaryAbsent() {
        var supplier = supplierOf(List.of(BASELINE_1, BASELINE_BLANK, CANARY_1));
        var selected = supplier.get(requestWithHeader("v3")).blockFirst();
        assertThat(selected).containsExactlyInAnyOrder(BASELINE_1, BASELINE_BLANK);
    }

    @Test
    @DisplayName("正常流量隔离灰度节点，仅路由到基线实例")
    void isolatesNormalTrafficFromCanaryInstances() {
        var supplier = supplierOf(List.of(BASELINE_1, CANARY_1, V2_1));
        var selected = supplier.get().blockFirst();
        assertThat(selected).containsExactly(BASELINE_1);
    }

    @Test
    @DisplayName("全集群无基线实例时兜底返回全部实例")
    void fallsBackToAllWhenNoBaselineExists() {
        var supplier = supplierOf(List.of(CANARY_1, V2_1));
        var selected = supplier.get().blockFirst();
        assertThat(selected).containsExactlyInAnyOrder(CANARY_1, V2_1);
    }

    @Test
    @DisplayName("未带 RequestData 时读取 PressureTestContext 灰度标签；Header 优先于 ThreadLocal；false 视为无灰度")
    void resolvesThreadLocalFallbackAndHeaderPrecedenceAndIgnoresFalse() {
        var supplier = supplierOf(List.of(BASELINE_1, CANARY_1, V2_1));

        PressureTestContext.setGrayTag("v2");
        assertThat(supplier.get().blockFirst()).containsExactly(V2_1);

        // Header 优先于 ThreadLocal
        assertThat(supplier.get(requestWithHeader("canary")).blockFirst()).containsExactly(CANARY_1);

        // "false" 视为无灰度标签（当 ThreadLocal 也为空时走基线）
        PressureTestContext.clear();
        assertThat(supplier.get(requestWithHeader("false")).blockFirst()).containsExactly(BASELINE_1);
    }

    private static GrayRoutingServiceInstanceListSupplier supplierOf(List<ServiceInstance> instances) {
        ServiceInstanceListSupplier delegate = new ServiceInstanceListSupplier() {
            @Override
            public String getServiceId() {
                return "system";
            }

            @Override
            public Flux<List<ServiceInstance>> get() {
                return Flux.just(instances);
            }
        };
        return new GrayRoutingServiceInstanceListSupplier(delegate);
    }

    private static DefaultRequest<RequestDataContext> requestWithHeader(String grayValue) {
        HttpHeaders headers = new HttpHeaders();
        headers.set(PressureTestContext.PRESSURE_TEST_HEADER, grayValue);
        RequestData data = new RequestData(HttpMethod.GET, URI.create("http://system/users"), headers, null, Map.of());
        return new DefaultRequest<>(new RequestDataContext(data));
    }

    private static ServiceInstance instance(String id, Map<String, String> metadata) {
        return new DefaultServiceInstance(id, "system", "127.0.0.1", 8082, false, metadata);
    }
}
