package com.eagle.gateway.filter;

import com.eagle.common.dto.ErrorResult;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * 请求增强过滤器：注入 Request ID + 透传真实客户端 IP（Servlet）。
 *
 * <p>order = {@code HIGHEST_PRECEDENCE + 5}，紧随 {@code RequestIdMdcFilter} 与 {@code CorsFilter}
 * 之后执行，确保后续过滤器、下游代理请求与全局异常处理器都能拿到一致的 {@code requestId} 与 {@code clientIp}。
 *
 * @author eagle
 */
@Component
public class RequestEnrichmentFilter extends OncePerRequestFilter implements Ordered {

    public static final String REQUEST_ID_HEADER = "X-Request-Id";
    public static final String REAL_IP_HEADER = "X-Real-IP";
    public static final String FORWARDED_FOR_HEADER = "X-Forwarded-For";
    public static final String REQUEST_ID_ATTRIBUTE = "eagle.requestId";
    public static final String CLIENT_IP_ATTRIBUTE = "eagle.clientIp";

    @Override
    protected void doFilterInternal(@NonNull HttpServletRequest request,
                                    @NonNull HttpServletResponse response,
                                    @NonNull FilterChain filterChain) throws ServletException, IOException {
        String requestId = resolveRequestId(request);
        String clientIp = resolveClientIp(request);

        request.setAttribute(REQUEST_ID_ATTRIBUTE, requestId);
        request.setAttribute(CLIENT_IP_ATTRIBUTE, clientIp);

        // 确保响应头 X-Request-Id 最终为单一值（把下游代理回写的 addHeader 转为覆盖语义）
        response.setHeader(REQUEST_ID_HEADER, requestId);

        HttpServletRequest wrappedRequest = new EnrichedRequestWrapper(request, requestId, clientIp);
        HttpServletResponse wrappedResponse = new SingleRequestIdResponseWrapper(response);
        filterChain.doFilter(wrappedRequest, wrappedResponse);
    }

    private String resolveRequestId(HttpServletRequest request) {
        String mdcRequestId = MDC.get(ErrorResult.MDC_REQUEST_ID);
        if (mdcRequestId != null && !mdcRequestId.isBlank()) {
            return mdcRequestId;
        }
        String upstream = request.getHeader(REQUEST_ID_HEADER);
        if (upstream != null && !upstream.isBlank()) {
            return upstream;
        }
        return UUID.randomUUID().toString();
    }

    private String resolveClientIp(HttpServletRequest request) {
        String upstreamRealIp = request.getHeader(REAL_IP_HEADER);
        if (upstreamRealIp != null && !upstreamRealIp.isBlank()) {
            return upstreamRealIp;
        }
        String xff = request.getHeader(FORWARDED_FOR_HEADER);
        if (xff != null && !xff.isBlank() && !"unknown".equalsIgnoreCase(xff)) {
            return xff.split(",")[0].trim();
        }
        String remoteAddr = request.getRemoteAddr();
        return remoteAddr != null && !remoteAddr.isBlank() ? remoteAddr : "unknown";
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE + 5;
    }

    private static final class EnrichedRequestWrapper extends HttpServletRequestWrapper {

        private final String requestId;
        private final String clientIp;

        private EnrichedRequestWrapper(HttpServletRequest request, String requestId, String clientIp) {
            super(request);
            this.requestId = requestId;
            this.clientIp = clientIp;
        }

        @Override
        public @Nullable String getHeader(String name) {
            if (REQUEST_ID_HEADER.equalsIgnoreCase(name)) {
                return requestId;
            }
            if (REAL_IP_HEADER.equalsIgnoreCase(name)) {
                return clientIp;
            }
            return super.getHeader(name);
        }

        @Override
        public Enumeration<String> getHeaders(String name) {
            if (REQUEST_ID_HEADER.equalsIgnoreCase(name)) {
                return Collections.enumeration(List.of(requestId));
            }
            if (REAL_IP_HEADER.equalsIgnoreCase(name)) {
                return Collections.enumeration(List.of(clientIp));
            }
            return super.getHeaders(name);
        }

        @Override
        public Enumeration<String> getHeaderNames() {
            Set<String> names = new LinkedHashSet<>();
            Enumeration<String> upstream = super.getHeaderNames();
            if (upstream != null) {
                while (upstream.hasMoreElements()) {
                    names.add(upstream.nextElement());
                }
            }
            if (names.stream().noneMatch(REQUEST_ID_HEADER::equalsIgnoreCase)) {
                names.add(REQUEST_ID_HEADER);
            }
            if (names.stream().noneMatch(REAL_IP_HEADER::equalsIgnoreCase)) {
                names.add(REAL_IP_HEADER);
            }
            return Collections.enumeration(new ArrayList<>(names));
        }
    }

    private static final class SingleRequestIdResponseWrapper extends HttpServletResponseWrapper {

        private SingleRequestIdResponseWrapper(HttpServletResponse response) {
            super(response);
        }

        @Override
        public void addHeader(String name, String value) {
            if (REQUEST_ID_HEADER.equalsIgnoreCase(name)) {
                super.setHeader(name, value);
                return;
            }
            super.addHeader(name, value);
        }
    }
}
