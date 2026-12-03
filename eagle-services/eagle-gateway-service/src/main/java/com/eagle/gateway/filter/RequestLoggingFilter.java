package com.eagle.gateway.filter;

import com.eagle.common.dto.ErrorResult;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.slf4j.MDC;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.Ordered;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;

/**
 * 网关请求日志过滤器（Servlet）。
 *
 * <p>在请求进入链前向响应头写入 {@code X-Trace-Id}（若存在当前链路），
 * 并在请求结束后记录方法、路径、状态码、耗时、客户端 IP、{@code requestId} 与 {@code traceId}；
 * 对 {@code /actuator/health} 探活路径降级为 DEBUG，避免高频探活淹没生产日志。
 *
 * @author eagle
 */
@Slf4j
@Component
public class RequestLoggingFilter extends OncePerRequestFilter implements Ordered {

    public static final String TRACE_ID_HEADER = "X-Trace-Id";
    private static final String HEALTH_PATH = "/actuator/health";
    private static final String HEALTH_PREFIX = "/actuator/health/";

    @Nullable
    private final Tracer tracer;

    public RequestLoggingFilter(ObjectProvider<Tracer> tracerProvider) {
        this.tracer = tracerProvider.getIfAvailable();
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        Instant start = Instant.now();
        String method = request.getMethod();
        String path = request.getRequestURI();
        String clientIp = getClientIp(request);
        String traceId = extractTraceId();
        if (!"-".equals(traceId) && !response.containsHeader(TRACE_ID_HEADER)) {
            response.setHeader(TRACE_ID_HEADER, traceId);
        }

        try {
            filterChain.doFilter(request, response);
        } finally {
            long millis = Duration.between(start, Instant.now()).toMillis();
            String requestId = resolveRequestId(request);
            if (isHealthProbe(path)) {
                log.debug("[Gateway] {} {} {} {}ms from {} requestId={} traceId={}",
                        method, path, response.getStatus(), millis, clientIp, requestId, traceId);
            } else {
                log.info("[Gateway] {} {} {} {}ms from {} requestId={} traceId={}",
                        method, path, response.getStatus(), millis, clientIp, requestId, traceId);
            }
        }
    }

    private boolean isHealthProbe(String path) {
        return HEALTH_PATH.equals(path) || path.startsWith(HEALTH_PREFIX);
    }

    private String resolveRequestId(HttpServletRequest request) {
        String mdc = MDC.get(ErrorResult.MDC_REQUEST_ID);
        if (mdc != null && !mdc.isBlank()) {
            return mdc;
        }
        Object attr = request.getAttribute(RequestEnrichmentFilter.REQUEST_ID_ATTRIBUTE);
        return attr instanceof String rid && !rid.isBlank() ? rid : "-";
    }

    private String extractTraceId() {
        if (tracer == null) {
            return "-";
        }
        Span span = tracer.currentSpan();
        return span != null ? span.context().traceId() : "-";
    }

    private String getClientIp(HttpServletRequest request) {
        Object attr = request.getAttribute(RequestEnrichmentFilter.CLIENT_IP_ATTRIBUTE);
        if (attr instanceof String cached && !cached.isBlank()) {
            return cached;
        }
        String ip = request.getHeader("X-Forwarded-For");
        if (ip == null || ip.isEmpty() || "unknown".equalsIgnoreCase(ip)) {
            ip = request.getHeader("X-Real-IP");
        }
        if (ip == null || ip.isEmpty() || "unknown".equalsIgnoreCase(ip)) {
            String remote = request.getRemoteAddr();
            ip = remote != null && !remote.isBlank() ? remote : "unknown";
        }
        return ip.split(",")[0].trim();
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE + 30;
    }
}
