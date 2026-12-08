package com.eagle.monolith.web;

import com.eagle.common.constant.SecurityConstants;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.Collections;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("单体内部路径阻断与安全头过滤器")
class MonolithInternalPathBlockingFilterTest {

    private final MonolithInternalPathBlockingFilter filter = new MonolithInternalPathBlockingFilter();

    @ParameterizedTest
    @ValueSource(strings = {
            "/internal/accounts/1",
            "/auth/internal/accounts/1",
            "/system/internal/authorization/1",
            "/%69nternal/accounts/1",
            "/%2569nternal/accounts/1",
            "/internal;v=1/accounts/1",
            "/auth/actuator/health",
            "/system/actuator/env"
    })
    @DisplayName("拦截外部对 internal 路径、编码绕过及带前缀 actuator 路径的访问")
    void shouldBlockInternalAndPrefixedActuatorPaths(String path) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", path);
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicBoolean invoked = new AtomicBoolean(false);

        filter.doFilter(request, response, (req, res) -> invoked.set(true));

        assertThat(invoked).isFalse();
        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getHeader("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(response.getHeader("X-Frame-Options")).isEqualTo("SAMEORIGIN");
        assertThat(response.getHeader("Referrer-Policy")).isEqualTo("strict-origin-when-cross-origin");
    }

    @Test
    @DisplayName("放行根路径 /actuator/health 与业务路径并剥离伪造 X-Internal-Token")
    void shouldAllowRootActuatorAndStripInternalTokenHeader() throws Exception {
        MockHttpServletRequest actuatorRequest = new MockHttpServletRequest("GET", "/actuator/health");
        MockHttpServletResponse actuatorResponse = new MockHttpServletResponse();
        AtomicBoolean actuatorPassed = new AtomicBoolean(false);
        filter.doFilter(actuatorRequest, actuatorResponse, (req, res) -> actuatorPassed.set(true));
        assertThat(actuatorPassed).isTrue();

        MockHttpServletRequest apiRequest = new MockHttpServletRequest("GET", "/system/users");
        apiRequest.addHeader(SecurityConstants.INTERNAL_TOKEN_HEADER, "forged");
        apiRequest.addHeader("X-Custom", "ok");
        AtomicReference<HttpServletRequest> captured = new AtomicReference<>();

        filter.doFilter(apiRequest, new MockHttpServletResponse(),
                (req, res) -> captured.set((HttpServletRequest) req));

        HttpServletRequest wrapped = captured.get();
        assertThat(wrapped.getHeader(SecurityConstants.INTERNAL_TOKEN_HEADER)).isNull();
        assertThat(Collections.list(wrapped.getHeaders(SecurityConstants.INTERNAL_TOKEN_HEADER))).isEmpty();
        assertThat(Collections.list(wrapped.getHeaderNames()))
                .contains("X-Custom")
                .doesNotContain(SecurityConstants.INTERNAL_TOKEN_HEADER);
    }
}
