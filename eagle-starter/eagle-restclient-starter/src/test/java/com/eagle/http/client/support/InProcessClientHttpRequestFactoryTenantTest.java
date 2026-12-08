package com.eagle.http.client.support;

import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.common.tenant.TenantProperties;
import com.eagle.common.tenant.TenantRuntime;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.context.ConfigurableWebApplicationContext;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.servlet.DispatcherServlet;

import java.io.IOException;
import java.net.URI;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * {@link InProcessClientHttpRequestFactory} 多租户上下文隔离与还原单元测试。
 */
@DisplayName("进程内直调多租户上下文隔离")
class InProcessClientHttpRequestFactoryTenantTest {

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
        TenantRuntime.reset();
        SecurityContextHolder.clearContext();
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    @DisplayName("无租户头的进程内请求不应泄漏外层租户上下文，返回后应恢复外层租户")
    void shouldClearTenantContextInsideServletWhenHeaderAbsentAndRestoreOuter() throws Exception {
        enableTenant("X-Tenant-Id");
        TenantContextHolder.setTenantId("t-outer");

        AtomicReference<String> innerTenant = new AtomicReference<>("UNSET");
        AtomicBoolean innerIgnore = new AtomicBoolean(true);
        InProcessClientHttpRequestFactory factory = factoryWithServlet((req, res) -> {
            innerTenant.set(TenantContextHolder.getTenantId());
            innerIgnore.set(TenantContextHolder.isIgnoreTenant());
        });

        try (var resp = factory.createRequest(URI.create("http://system/internal/ping"), HttpMethod.GET).execute()) {
            assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.OK);
        }

        assertThat(innerTenant.get()).isNull();
        assertThat(innerIgnore.get()).isFalse();
        assertThat(TenantContextHolder.getTenantId()).isEqualTo("t-outer");
        assertThat(TenantContextHolder.isIgnoreTenant()).isFalse();
    }

    @Test
    @DisplayName("携带有效租户头的进程内请求应切换到目标租户，返回后恢复外层租户与忽略标记")
    void shouldSwitchToHeaderTenantInsideServletAndRestoreOuterContext() throws Exception {
        enableTenant("X-Tenant-Id");

        AtomicReference<String> innerTenant = new AtomicReference<>();
        AtomicBoolean innerIgnore = new AtomicBoolean(true);
        InProcessClientHttpRequestFactory factory = factoryWithServlet((req, res) -> {
            innerTenant.set(TenantContextHolder.getTenantId());
            innerIgnore.set(TenantContextHolder.isIgnoreTenant());
        });

        TenantContextHolder.runAsTenant("t-outer", () -> TenantContextHolder.runIgnoringTenant(() -> {
            try {
                var req = factory.createRequest(URI.create("http://system/internal/ping"), HttpMethod.GET);
                req.getHeaders().set("X-Tenant-Id", "t-inner");
                try (var resp = req.execute()) {
                    assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.OK);
                }
            } catch (IOException ex) {
                throw new IllegalStateException(ex);
            }
            assertThat(TenantContextHolder.getTenantId()).isEqualTo("t-outer");
            assertThat(TenantContextHolder.isIgnoreTenant()).isTrue();
        }));

        assertThat(innerTenant.get()).isEqualTo("t-inner");
        assertThat(innerIgnore.get()).isFalse();
        assertThat(TenantContextHolder.getTenantId()).isNull();
        assertThat(TenantContextHolder.isIgnoreTenant()).isFalse();
    }

    @Test
    @DisplayName("携带非法或保留租户头的进程内请求应清空内部租户上下文并恢复外层租户")
    void shouldClearInnerTenantWhenHeaderInvalidAndRestoreOuter() throws Exception {
        enableTenant("X-Tenant-Id");
        TenantContextHolder.setTenantId("t-outer");

        AtomicReference<String> innerTenant = new AtomicReference<>("UNSET");
        InProcessClientHttpRequestFactory factory = factoryWithServlet((req, res) ->
                innerTenant.set(TenantContextHolder.getTenantId()));

        var req = factory.createRequest(URI.create("http://system/internal/ping"), HttpMethod.GET);
        req.getHeaders().set("X-Tenant-Id", TenantContextHolder.ROOT_TENANT_ID);
        try (var resp = req.execute()) {
            assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.OK);
        }

        assertThat(innerTenant.get()).isNull();
        assertThat(TenantContextHolder.getTenantId()).isEqualTo("t-outer");
    }

    @Test
    @DisplayName("进程内请求抛出异常时仍应恢复外层租户上下文")
    void shouldRestoreOuterTenantEvenWhenServletThrows() {
        enableTenant("X-Tenant-Id");
        TenantContextHolder.setTenantId("t-outer");

        AtomicReference<String> innerTenant = new AtomicReference<>();
        InProcessClientHttpRequestFactory factory = factoryWithServlet((req, res) -> {
            innerTenant.set(TenantContextHolder.getTenantId());
            throw new ServletException("boom");
        });

        var req = factory.createRequest(URI.create("http://system/internal/fail"), HttpMethod.GET);
        req.getHeaders().set("X-Tenant-Id", "t-inner");
        assertThatThrownBy(req::execute)
                .isInstanceOf(IOException.class)
                .hasMessageContaining("In-process request dispatch failed");

        assertThat(innerTenant.get()).isEqualTo("t-inner");
        assertThat(TenantContextHolder.getTenantId()).isEqualTo("t-outer");
    }

    @FunctionalInterface
    private interface ServletHandler {
        void handle(ServletRequest req, ServletResponse res) throws ServletException, IOException;
    }

    @SuppressWarnings("unchecked")
    private static InProcessClientHttpRequestFactory factoryWithServlet(ServletHandler handler) {
        DispatcherServlet servlet = new DispatcherServlet((ConfigurableWebApplicationContext) null) {
            @Override
            public void service(ServletRequest req, ServletResponse res) throws ServletException, IOException {
                handler.handle(req, res);
            }
        };
        ObjectProvider<DispatcherServlet> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(servlet);
        return new InProcessClientHttpRequestFactory(provider);
    }

    private static void enableTenant(String headerName) {
        TenantProperties props = new TenantProperties();
        props.setEnabled(true);
        props.setHeaderName(headerName);
        TenantRuntime.configureForTest(props);
    }
}
