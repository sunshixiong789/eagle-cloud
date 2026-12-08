package com.eagle.monolith.web;

import com.eagle.common.constant.SecurityConstants;
import com.eagle.common.dto.ErrorResult;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.Ordered;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;

/**
 * 单体模式内部路径阻断与基础安全响应头过滤器（替代原网关层 {@code InternalPathBlockingFilter}）。
 *
 * <p>在路径前缀剥离前校验原始、一次解码与二次解码路径（同时剥离矩阵参数）：
 * <ul>
 *   <li>任意路径段为 {@code internal} 时直接返回 403</li>
 *   <li>非根路径 {@code /actuator/**} 却含 {@code actuator} 段（如 {@code /auth/actuator/**}、
 *       {@code /system/actuator/**}）时返回 403</li>
 *   <li>剥离外部伪造的 {@code X-Internal-Token} 请求头，并追加基础安全响应头</li>
 * </ul>
 */
@Slf4j
@Component
public class MonolithInternalPathBlockingFilter extends OncePerRequestFilter implements Ordered {

    private static final String INTERNAL_SEGMENT = "internal";
    private static final String ACTUATOR_SEGMENT = "actuator";
    private static final String INTERNAL_BLOCKED_MSG = "internal API not exposed";
    private static final String ACTUATOR_BLOCKED_MSG = "prefixed actuator API not exposed";

    private static final String HEADER_X_CONTENT_TYPE_OPTIONS = "X-Content-Type-Options";
    private static final String HEADER_X_FRAME_OPTIONS = "X-Frame-Options";
    private static final String HEADER_REFERRER_POLICY = "Referrer-Policy";

    private final ObjectMapper objectMapper;

    @Autowired
    public MonolithInternalPathBlockingFilter(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    MonolithInternalPathBlockingFilter() {
        this(new ObjectMapper());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        applyDefaultSecurityHeaders(response);

        String rawPath = request.getRequestURI();
        String blockedMessage = detectBlockedReason(rawPath);
        if (blockedMessage != null) {
            log.warn("blocked external access [{}]: path={}, remoteAddr={}, method={}",
                    blockedMessage, rawPath, request.getRemoteAddr(), request.getMethod());

            ErrorResult errorResult = ErrorResult.of(HttpStatus.FORBIDDEN, blockedMessage, rawPath);
            response.setStatus(HttpStatus.FORBIDDEN.value());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.getWriter().write(objectMapper.writeValueAsString(errorResult));
            return;
        }

        if (request.getHeader(SecurityConstants.INTERNAL_TOKEN_HEADER) == null) {
            filterChain.doFilter(request, response);
            return;
        }
        filterChain.doFilter(new StripInternalTokenRequestWrapper(request), response);
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE + 5;
    }

    private void applyDefaultSecurityHeaders(HttpServletResponse response) {
        setHeaderIfAbsent(response, HEADER_X_CONTENT_TYPE_OPTIONS, "nosniff");
        setHeaderIfAbsent(response, HEADER_X_FRAME_OPTIONS, "SAMEORIGIN");
        setHeaderIfAbsent(response, HEADER_REFERRER_POLICY, "strict-origin-when-cross-origin");
    }

    private static void setHeaderIfAbsent(HttpServletResponse response, String name, String value) {
        if (!response.containsHeader(name)) {
            response.setHeader(name, value);
        }
    }

    private @Nullable String detectBlockedReason(@Nullable String rawPath) {
        if (rawPath == null || rawPath.isEmpty()) {
            return null;
        }
        String decodedOnce = safeUrlDecode(rawPath);
        String decodedTwice = safeUrlDecode(decodedOnce);

        for (String candidate : new String[]{rawPath, decodedOnce, decodedTwice}) {
            String reason = inspectPath(candidate);
            if (reason != null) {
                return reason;
            }
        }
        return null;
    }

    private static @Nullable String inspectPath(@Nullable String path) {
        if (path == null || path.isEmpty()) {
            return null;
        }
        String[] rawSegments = path.split("[/\\\\]+");
        List<String> segments = new ArrayList<>(rawSegments.length);
        for (String rawSegment : rawSegments) {
            if (rawSegment.isEmpty()) {
                continue;
            }
            int semicolon = rawSegment.indexOf(';');
            String normalized = (semicolon >= 0 ? rawSegment.substring(0, semicolon) : rawSegment)
                    .toLowerCase(Locale.ROOT);
            if (!normalized.isEmpty()) {
                segments.add(normalized);
            }
        }
        if (segments.isEmpty()) {
            return null;
        }
        for (String segment : segments) {
            if (INTERNAL_SEGMENT.equals(segment)) {
                return INTERNAL_BLOCKED_MSG;
            }
        }
        if (!ACTUATOR_SEGMENT.equals(segments.get(0))) {
            for (int i = 1; i < segments.size(); i++) {
                if (ACTUATOR_SEGMENT.equals(segments.get(i))) {
                    return ACTUATOR_BLOCKED_MSG;
                }
            }
        }
        return null;
    }

    private static @Nullable String safeUrlDecode(@Nullable String rawPath) {
        if (rawPath == null || rawPath.isEmpty()) {
            return rawPath;
        }
        try {
            return URLDecoder.decode(rawPath, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException ex) {
            return rawPath;
        }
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
