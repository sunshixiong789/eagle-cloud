package com.eagle.monolith.web;

import com.eagle.monolith.config.MonolithRoutingProperties;
import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("单体前缀剥离过滤器")
class MonolithPrefixStripFilterTest {

    @Test
    @DisplayName("剥离 /auth 与 /system 前缀并同步改写 requestURI/servletPath/pathInfo/requestURL")
    void shouldStripConfiguredServicePrefixes() throws Exception {
        MonolithPrefixStripFilter filter = new MonolithPrefixStripFilter(new MonolithRoutingProperties());

        assertRewritten(filter, "/auth/userinfo", "/userinfo", "/userinfo", null);
        assertRewritten(filter, "/auth/oauth-clients", "/oauth-clients", "/oauth-clients", null);
        assertRewritten(filter, "/system/users", "/users", "/users", null);
        assertRewritten(filter, "/system/ws-stomp/info", "/ws-stomp/info", "/ws-stomp/info", null);
        assertRewritten(filter, "/auth", "/", "/", null);
    }

    @Test
    @DisplayName("带 contextPath 与 pathInfo 时保留 contextPath 并剥离前缀")
    void shouldPreserveContextPathAndRewritePathInfo() throws Exception {
        MonolithPrefixStripFilter filter = new MonolithPrefixStripFilter(new MonolithRoutingProperties());
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/app/system/roles/1");
        request.setContextPath("/app");
        request.setServletPath("");
        request.setPathInfo("/system/roles/1");

        AtomicReference<HttpServletRequest> captured = new AtomicReference<>();
        filter.doFilter(request, new MockHttpServletResponse(), (req, res) -> captured.set((HttpServletRequest) req));

        HttpServletRequest wrapped = captured.get();
        assertThat(wrapped.getRequestURI()).isEqualTo("/app/roles/1");
        assertThat(wrapped.getServletPath()).isEmpty();
        assertThat(wrapped.getPathInfo()).isEqualTo("/roles/1");
        assertThat(wrapped.getRequestURL().toString()).endsWith("/app/roles/1");
    }

    @Test
    @DisplayName("未命中前缀或关闭开关时原样透传")
    void shouldPassThroughUnmatchedOrDisabledRequests() throws Exception {
        MonolithPrefixStripFilter filter = new MonolithPrefixStripFilter(new MonolithRoutingProperties());
        MockHttpServletRequest direct = new MockHttpServletRequest("GET", "/oauth2/token");
        AtomicReference<HttpServletRequest> captured = new AtomicReference<>();
        filter.doFilter(direct, new MockHttpServletResponse(), (req, res) -> captured.set((HttpServletRequest) req));
        assertThat(captured.get()).isSameAs(direct);

        MonolithRoutingProperties disabledProps = new MonolithRoutingProperties();
        disabledProps.setStripPrefixEnabled(false);
        disabledProps.setStripPrefixes(List.of("/auth", "/system"));
        MonolithPrefixStripFilter disabledFilter = new MonolithPrefixStripFilter(disabledProps);
        MockHttpServletRequest prefixed = new MockHttpServletRequest("GET", "/system/users");
        disabledFilter.doFilter(prefixed, new MockHttpServletResponse(),
                (req, res) -> captured.set((HttpServletRequest) req));
        assertThat(captured.get()).isSameAs(prefixed);
    }

    private static void assertRewritten(MonolithPrefixStripFilter filter,
                                        String rawUri,
                                        String expectedUri,
                                        String expectedServletPath,
                                        String expectedPathInfo) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", rawUri);
        request.setServletPath(rawUri);
        AtomicReference<HttpServletRequest> captured = new AtomicReference<>();
        FilterChain chain = (req, res) -> captured.set((HttpServletRequest) req);

        filter.doFilter(request, new MockHttpServletResponse(), chain);

        HttpServletRequest wrapped = captured.get();
        assertThat(wrapped.getRequestURI()).isEqualTo(expectedUri);
        assertThat(wrapped.getServletPath()).isEqualTo(expectedServletPath);
        assertThat(wrapped.getPathInfo()).isEqualTo(expectedPathInfo);
    }
}
