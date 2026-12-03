package com.eagle.gateway.filter;

import com.eagle.common.dto.ErrorResult;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.TraceContext;
import io.micrometer.tracing.Tracer;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.core.Ordered;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("RequestLoggingFilter 请求日志与 TraceId 回写")
class RequestLoggingFilterTest {

    @AfterEach
    void clearMdc() {
        MDC.clear();
    }

    @Test
    @DisplayName("存在当前 Span 时写入 X-Trace-Id 响应头并放行请求")
    void writesTraceIdHeaderWhenSpanActive() throws ServletException, IOException {
        Tracer tracer = mock(Tracer.class);
        Span span = mock(Span.class);
        TraceContext context = mock(TraceContext.class);
        when(tracer.currentSpan()).thenReturn(span);
        when(span.context()).thenReturn(context);
        when(context.traceId()).thenReturn("4bf92f3577b34da6a3ce929d0e0e4736");

        StaticListableBeanFactory bf = new StaticListableBeanFactory();
        bf.addBean("tracer", tracer);
        RequestLoggingFilter filter = new RequestLoggingFilter(bf.getBeanProvider(Tracer.class));

        MDC.put(ErrorResult.MDC_REQUEST_ID, "req-1");
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/system/users");
        request.setAttribute(RequestEnrichmentFilter.CLIENT_IP_ATTRIBUTE, "203.0.113.10");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        verify(chain).doFilter(request, response);
        assertThat(response.getHeader(RequestLoggingFilter.TRACE_ID_HEADER))
                .isEqualTo("4bf92f3577b34da6a3ce929d0e0e4736");
        assertThat(filter.getOrder()).isEqualTo(Ordered.HIGHEST_PRECEDENCE + 30);
    }

    @Test
    @DisplayName("Tracer 缺失且为探活路径时正常放行且不写入 X-Trace-Id")
    void handlesHealthProbeWithoutTracer() throws ServletException, IOException {
        StaticListableBeanFactory bf = new StaticListableBeanFactory();
        RequestLoggingFilter filter = new RequestLoggingFilter(bf.getBeanProvider(Tracer.class));

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/actuator/health");
        request.addHeader("X-Forwarded-For", "192.168.1.5, 10.0.0.1");
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);

        filter.doFilter(request, response, chain);

        verify(chain).doFilter(request, response);
        assertThat(response.getHeader(RequestLoggingFilter.TRACE_ID_HEADER)).isNull();
    }
}
