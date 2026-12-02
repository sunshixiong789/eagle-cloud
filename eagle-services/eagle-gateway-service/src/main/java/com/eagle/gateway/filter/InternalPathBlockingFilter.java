package com.eagle.gateway.filter;

import com.eagle.common.constant.SecurityConstants;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.core.Ordered;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;

/**
 * 网关层禁止外部访问 {@code /internal/**} 内部 API（Servlet）。
 *
 * <p>任何包含 {@code /internal/} 段的 URI（无论位于路径前还是被服务名包裹）一律返回 403；
 * 放行的外部请求会剥离伪造的 {@code X-Internal-Token} 请求头，防止透传到下游服务。
 *
 * @author sunshixiong
 */
@Slf4j
@Component
public class InternalPathBlockingFilter extends OncePerRequestFilter implements Ordered {

    private static final String INTERNAL_SEGMENT = "/internal/";

    private static final String FORBIDDEN_BODY =
            "{\"status\":403,\"error\":\"Forbidden\",\"message\":\"internal API not exposed via gateway\"}";

    @Override
    protected void doFilterInternal(@NonNull HttpServletRequest request,
                                    @NonNull HttpServletResponse response,
                                    @NonNull FilterChain filterChain) throws ServletException, IOException {
        String rawPath = request.getRequestURI();
        String decodedPath = safeUrlDecode(rawPath);

        if (containsInternalSegment(rawPath) || containsInternalSegment(decodedPath)) {
            Object attr = request.getAttribute(RequestEnrichmentFilter.CLIENT_IP_ATTRIBUTE);
            String clientIp = attr instanceof String s && !s.isBlank() ? s : "unknown";
            log.warn("blocked external access to internal API: path={}, decodedPath={}, clientIp={}, method={}",
                    rawPath, decodedPath, clientIp, request.getMethod());

            response.setStatus(HttpStatus.FORBIDDEN.value());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.getWriter().write(FORBIDDEN_BODY);
            return;
        }

        if (request.getHeader(SecurityConstants.INTERNAL_TOKEN_HEADER) == null) {
            filterChain.doFilter(request, response);
            return;
        }
        filterChain.doFilter(new StripInternalTokenRequestWrapper(request), response);
    }

    private boolean containsInternalSegment(@Nullable String path) {
        if (path == null || path.isEmpty()) {
            return false;
        }
        String lower = path.toLowerCase();
        return lower.startsWith("/internal/")
                || lower.contains(INTERNAL_SEGMENT)
                || lower.endsWith("/internal");
    }

    /**
     * 对 URI 做 URL 解码；畸形编码返回原值，避免抛出异常触发 500。
     */
    @Nullable String safeUrlDecode(@Nullable String rawPath) {
        if (rawPath == null || rawPath.isEmpty()) {
            return rawPath;
        }
        try {
            return URLDecoder.decode(rawPath, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException ex) {
            return rawPath;
        }
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE + 10;
    }

    private static final class StripInternalTokenRequestWrapper extends HttpServletRequestWrapper {

        private StripInternalTokenRequestWrapper(HttpServletRequest request) {
            super(request);
        }

        @Override
        public @Nullable String getHeader(String name) {
            if (SecurityConstants.INTERNAL_TOKEN_HEADER.equalsIgnoreCase(name)) {
                return null;
            }
            return super.getHeader(name);
        }

        @Override
        public Enumeration<String> getHeaders(String name) {
            if (SecurityConstants.INTERNAL_TOKEN_HEADER.equalsIgnoreCase(name)) {
                return Collections.emptyEnumeration();
            }
            return super.getHeaders(name);
        }

        @Override
        public Enumeration<String> getHeaderNames() {
            List<String> filtered = new ArrayList<>();
            Enumeration<String> names = super.getHeaderNames();
            if (names != null) {
                while (names.hasMoreElements()) {
                    String name = names.nextElement();
                    if (!SecurityConstants.INTERNAL_TOKEN_HEADER.equalsIgnoreCase(name)) {
                        filtered.add(name);
                    }
                }
            }
            return Collections.enumeration(filtered);
        }
    }
}
