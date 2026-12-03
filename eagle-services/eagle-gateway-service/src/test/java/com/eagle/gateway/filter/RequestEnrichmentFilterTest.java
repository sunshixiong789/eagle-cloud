package com.eagle.gateway.filter;

import com.eagle.common.dto.ErrorResult;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.io.IOException;
import java.util.Collections;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

@DisplayName("RequestEnrichmentFilter 请求增强与可信 IP 解析")
class RequestEnrichmentFilterTest {

    @AfterEach
    void clearMdc() {
        MDC.clear();
    }

    @Test
    @DisplayName("直连非可信代理时忽略伪造的 X-Real-IP 和 X-Forwarded-For")
    void ignoresSpoofedHeadersFromUntrustedRemote() throws ServletException, IOException {
        RequestEnrichmentFilter filter = new RequestEnrichmentFilter("10\\.0\\.0\\..*");
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/system/users");
        request.setRemoteAddr("198.51.100.25");
        request.addHeader("X-Real-IP", "1.2.3.4");
        request.addHeader("X-Forwarded-For", "5.6.7.8, 10.0.0.1");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        ArgumentCaptor<HttpServletRequest> reqCaptor = ArgumentCaptor.forClass(HttpServletRequest.class);
        verify(chain).doFilter(reqCaptor.capture(), any());
        HttpServletRequest enriched = reqCaptor.getValue();
        assertThat(enriched.getHeader("X-Real-IP")).isEqualTo("198.51.100.25");
        assertThat(request.getAttribute(RequestEnrichmentFilter.CLIENT_IP_ATTRIBUTE)).isEqualTo("198.51.100.25");
    }

    @Test
    @DisplayName("直连可信代理时从右向左剥离可信跳数提取真实客户端 IP")
    void resolvesClientIpFromRightToLeftForTrustedProxies() throws ServletException, IOException {
        RequestEnrichmentFilter filter = new RequestEnrichmentFilter("10\\.0\\.0\\..*|172\\.16\\.0\\..*");
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/system/users");
        request.setRemoteAddr("10.0.0.8");
        request.addHeader("X-Forwarded-For", "9.9.9.9, 203.0.113.42, 172.16.0.5");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        ArgumentCaptor<HttpServletRequest> reqCaptor = ArgumentCaptor.forClass(HttpServletRequest.class);
        verify(chain).doFilter(reqCaptor.capture(), any());
        assertThat(reqCaptor.getValue().getHeader("X-Real-IP")).isEqualTo("203.0.113.42");
    }

    @Test
    @DisplayName("trusted-proxies 为通配 .* 时回退取 XFF 最左侧有效 IP")
    void fallsBackToLeftmostXffWhenAllHopsMatchWildcard() {
        RequestEnrichmentFilter filter = new RequestEnrichmentFilter(".*");
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/auth/login");
        request.setRemoteAddr("127.0.0.1");
        request.addHeader("X-Forwarded-For", "203.0.113.9, 10.0.0.2");

        assertThat(filter.resolveClientIp(request)).isEqualTo("203.0.113.9");
    }

    @Test
    @DisplayName("复用 MDC requestId、覆盖单值 X-Request-Id 并设置默认安全响应头")
    void injectsRequestIdSecurityHeadersAndSingleValueResponseWrapper() throws ServletException, IOException {
        MDC.put(ErrorResult.MDC_REQUEST_ID, "req-mdc-123");
        RequestEnrichmentFilter filter = new RequestEnrichmentFilter(".*");
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/system/users");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        doAnswer(invocation -> {
            HttpServletResponse wrappedResp = invocation.getArgument(1);
            wrappedResp.addHeader("X-Request-Id", "req-mdc-123");
            wrappedResp.addHeader("X-Custom", "v1");
            wrappedResp.addHeader("X-Custom", "v2");
            return null;
        }).when(chain).doFilter(any(), any());

        filter.doFilter(request, response, chain);

        ArgumentCaptor<HttpServletRequest> reqCaptor = ArgumentCaptor.forClass(HttpServletRequest.class);
        verify(chain).doFilter(reqCaptor.capture(), any());
        HttpServletRequest enriched = reqCaptor.getValue();

        assertThat(enriched.getHeader("X-Request-Id")).isEqualTo("req-mdc-123");
        assertThat(Collections.list(enriched.getHeaders("X-Request-Id"))).containsExactly("req-mdc-123");
        assertThat(Collections.list(enriched.getHeaderNames())).contains("X-Request-Id", "X-Real-IP");

        assertThat(response.getHeaders("X-Request-Id")).containsExactly("req-mdc-123");
        assertThat(response.getHeaders("X-Custom")).containsExactly("v1", "v2");
        assertThat(response.getHeader("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(response.getHeader("X-Frame-Options")).isEqualTo("SAMEORIGIN");
        assertThat(response.getHeader("Referrer-Policy")).isEqualTo("strict-origin-when-cross-origin");
    }

    @Test
    @DisplayName("无 MDC 与上游请求头时自动生成 UUID requestId")
    void generatesUuidWhenMissingRequestId() throws ServletException, IOException {
        RequestEnrichmentFilter filter = new RequestEnrichmentFilter((String) null);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/system/users");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        String requestId = response.getHeader("X-Request-Id");
        assertThat(requestId).isNotBlank();
        assertThat(request.getAttribute(RequestEnrichmentFilter.REQUEST_ID_ATTRIBUTE)).isEqualTo(requestId);
    }
}
