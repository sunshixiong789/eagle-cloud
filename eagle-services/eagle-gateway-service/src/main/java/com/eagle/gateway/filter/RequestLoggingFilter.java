package com.eagle.gateway.filter;

import io.micrometer.tracing.Tracer;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.Ordered;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/**
 * 网关请求日志过滤器（Servlet）。
 *
 * <p>记录请求方法、路径、状态码、耗时、客户端 IP 与链路追踪 ID。
 *
 * @author eagle
 */
@Slf4j
@Component
public class RequestLoggingFilter extends OncePerRequestFilter implements Ordered {

    @Nullable
    private final Tracer tracer;

    public RequestLoggingFilter(ObjectProvider<Tracer> tracerProvider) {
        this.tracer = tracerProvider.getIfAvailable();
    }

    @Override
    protected void doFilterInternal(@NonNull HttpServletRequest request,
                                    @NonNull HttpServletResponse response,
                                    @NonNull FilterChain filterChain) throws ServletException, IOException {
        Instant start = Instant.now();
        String method = request.getMethod();
        String path = request.getRequestURI();
        String clientIp = getClientIp(request);
        String traceId = extractTraceId();

        try {
            filterChain.doFilter(request, response);
        } finally {
            long millis = Duration.between(start, Instant.now()).toMillis();
            log.info("[Gateway] {} {} {} {}ms from {} traceId={}",
                    method, path, response.getStatus(), millis, clientIp, traceId);
        }
    }

    private String extractTraceId() {
        if (tracer == null || tracer.currentSpan() == null) {
            return "-";
        }
        return Objects.requireNonNull(tracer.currentSpan()).context().traceId();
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
