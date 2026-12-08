package com.eagle.http.client.interceptor;

import com.eagle.common.http.HttpClientProperties;
import com.eagle.common.pressuretest.PressureTestContext;
import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.common.tenant.TenantProperties;
import com.eagle.common.tenant.TenantRuntime;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.List;

import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.headerDoesNotExist;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/**
 * {@link PropagatingHeadersClientHttpRequestInterceptor} 多租户透传与清洗单元测试。
 */
@DisplayName("RestClient 多租户出站请求头透传与清洗")
class PropagatingHeadersTenantTest {

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
        PressureTestContext.clear();
        SecurityContextHolder.clearContext();
        TenantContextHolder.clear();
        TenantRuntime.reset();
    }

    @Test
    @DisplayName("多租户开启且无入站请求（异步/MQ/定时线程）时应从 TenantContextHolder 注入租户头")
    void shouldInjectTenantHeaderFromContextHolderWithoutInboundRequest() {
        TenantProperties tenantProperties = new TenantProperties();
        tenantProperties.setEnabled(true);
        TenantRuntime.configureForTest(tenantProperties);
        TenantContextHolder.setTenantId("t1");

        RestClient.Builder builder = RestClient.builder()
                .requestInterceptor(new PropagatingHeadersClientHttpRequestInterceptor());
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("/downstream"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("X-Tenant-Id", "t1"))
                .andRespond(withSuccess());

        builder.build().get().uri("/downstream").retrieve().toBodilessEntity();

        server.verify();
    }

    @Test
    @DisplayName("多租户开启且处于 runIgnoringTenant 时即使入站携带租户头也应移除出站租户头")
    void shouldRemoveTenantHeaderWhenIgnoringTenantEvenIfInboundHasHeader() {
        TenantProperties tenantProperties = new TenantProperties();
        tenantProperties.setEnabled(true);
        TenantRuntime.configureForTest(tenantProperties);

        MockHttpServletRequest inbound = new MockHttpServletRequest();
        inbound.addHeader("X-Tenant-Id", "t-inbound");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(inbound));

        HttpClientProperties httpProps = new HttpClientProperties();
        httpProps.setPropagatedHeaders(List.of("X-Tenant-Id", "X-Request-Id"));
        RestClient.Builder builder = RestClient.builder()
                .requestInterceptor(new PropagatingHeadersClientHttpRequestInterceptor(httpProps));
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("/downstream"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(headerDoesNotExist("X-Tenant-Id"))
                .andRespond(withSuccess());

        TenantContextHolder.runAsTenant("t1", () -> TenantContextHolder.runIgnoringTenant(() ->
                builder.build().get().uri("/downstream").retrieve().toBodilessEntity()));

        server.verify();
    }

    @Test
    @DisplayName("多租户开启且当前线程未绑定租户时应移除入站拷贝的租户头")
    void shouldRemoveTenantHeaderWhenUnboundEvenIfInboundHasHeader() {
        TenantProperties tenantProperties = new TenantProperties();
        tenantProperties.setEnabled(true);
        TenantRuntime.configureForTest(tenantProperties);

        MockHttpServletRequest inbound = new MockHttpServletRequest();
        inbound.addHeader("X-Tenant-Id", "t-inbound");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(inbound));

        HttpClientProperties httpProps = new HttpClientProperties();
        httpProps.setPropagatedHeaders(List.of("X-Tenant-Id"));
        RestClient.Builder builder = RestClient.builder()
                .requestInterceptor(new PropagatingHeadersClientHttpRequestInterceptor(httpProps));
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("/downstream"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(headerDoesNotExist("X-Tenant-Id"))
                .andRespond(withSuccess());

        builder.build().get().uri("/downstream").retrieve().toBodilessEntity();

        server.verify();
    }

    @Test
    @DisplayName("多租户开启时应以 TenantContextHolder 为准覆盖动态租户头名称")
    void shouldOverrideInboundHeaderWithContextHolderAndDynamicHeaderName() {
        TenantProperties tenantProperties = new TenantProperties();
        tenantProperties.setEnabled(true);
        tenantProperties.setHeaderName("X-Custom-Tenant");
        TenantRuntime.configureForTest(tenantProperties);
        TenantContextHolder.setTenantId("t-active");

        MockHttpServletRequest inbound = new MockHttpServletRequest();
        inbound.addHeader("X-Custom-Tenant", "t-stale");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(inbound));

        HttpClientProperties httpProps = new HttpClientProperties();
        httpProps.setPropagatedHeaders(List.of("X-Custom-Tenant"));
        RestClient.Builder builder = RestClient.builder()
                .requestInterceptor(new PropagatingHeadersClientHttpRequestInterceptor(httpProps));
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("/downstream"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("X-Custom-Tenant", "t-active"))
                .andRespond(withSuccess());

        builder.build().get().uri("/downstream").retrieve().toBodilessEntity();

        server.verify();
    }

    @Test
    @DisplayName("多租户关闭时保持原 propagatedHeaders 行为，不主动注入 TenantContextHolder")
    void shouldKeepLegacyPropagationBehaviorWhenTenantDisabled() {
        TenantProperties tenantProperties = new TenantProperties();
        tenantProperties.setEnabled(false);
        TenantRuntime.configureForTest(tenantProperties);
        TenantContextHolder.setTenantId("t1");

        RestClient.Builder noInboundBuilder = RestClient.builder()
                .requestInterceptor(new PropagatingHeadersClientHttpRequestInterceptor());
        MockRestServiceServer noInboundServer = MockRestServiceServer.bindTo(noInboundBuilder).build();
        noInboundServer.expect(requestTo("/downstream"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(headerDoesNotExist("X-Tenant-Id"))
                .andRespond(withSuccess());

        noInboundBuilder.build().get().uri("/downstream").retrieve().toBodilessEntity();
        noInboundServer.verify();

        MockHttpServletRequest inbound = new MockHttpServletRequest();
        inbound.addHeader("X-Tenant-Id", "t-inbound");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(inbound));
        HttpClientProperties httpProps = new HttpClientProperties();
        httpProps.setPropagatedHeaders(List.of("X-Tenant-Id"));
        RestClient.Builder inboundBuilder = RestClient.builder()
                .requestInterceptor(new PropagatingHeadersClientHttpRequestInterceptor(httpProps));
        MockRestServiceServer inboundServer = MockRestServiceServer.bindTo(inboundBuilder).build();
        inboundServer.expect(requestTo("/downstream"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("X-Tenant-Id", "t-inbound"))
                .andRespond(withSuccess());

        inboundBuilder.build().get().uri("/downstream").retrieve().toBodilessEntity();
        inboundServer.verify();
    }
}
