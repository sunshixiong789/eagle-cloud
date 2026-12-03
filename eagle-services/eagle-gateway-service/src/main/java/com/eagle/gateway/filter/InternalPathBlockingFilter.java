package com.eagle.gateway.filter;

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
 * 网关层禁止外部访问内部路径及下游 Actuator 端点（Servlet）。
 *
 * <p>同时检测原始路径、单次与二次 URL 解码路径，并剥离矩阵参数（如 {@code /internal;v=1}）：
 * <ul>
 *   <li>任意路径段为 {@code internal} 时返回 403</li>
 *   <li>非网关自身 {@code /actuator/**} 路径却包含 {@code actuator} 段（如下游 {@code /system/actuator/**}）时返回 403</li>
 *   <li>放行的外部请求会剥离伪造的 {@code X-Internal-Token} 请求头，防止透传到下游服务</li>
 * </ul>
 *
 * @author sunshixiong
 */
@Slf4j
@Component
public class InternalPathBlockingFilter extends OncePerRequestFilter implements Ordered {

    private static final String INTERNAL_SEGMENT = "internal";
    private static final String ACTUATOR_SEGMENT = "actuator";
    private static final String INTERNAL_BLOCKED_MSG = "internal API not exposed via gateway";
    private static final String ACTUATOR_BLOCKED_MSG = "downstream actuator API not exposed via gateway";

    private final ObjectMapper objectMapper;

    @Autowired
    public InternalPathBlockingFilter(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    InternalPathBlockingFilter() {
        this(new ObjectMapper());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String rawPath = request.getRequestURI();
        String blockedMessage = detectBlockedReason(rawPath);
        if (blockedMessage != null) {
            Object attr = request.getAttribute(RequestEnrichmentFilter.CLIENT_IP_ATTRIBUTE);
            String clientIp = attr instanceof String s && !s.isBlank() ? s : "unknown";
            log.warn("blocked external access [{}]: path={}, clientIp={}, method={}",
                    blockedMessage, rawPath, clientIp, request.getMethod());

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

    private @Nullable String inspectPath(@Nullable String path) {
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
        // 允许网关自身的 /actuator/**，拦截 /auth/actuator/**、/system/actuator/** 等下游探针路径
        if (!ACTUATOR_SEGMENT.equals(segments.get(0))) {
            for (int i = 1; i < segments.size(); i++) {
                if (ACTUATOR_SEGMENT.equals(segments.get(i))) {
                    return ACTUATOR_BLOCKED_MSG;
                }
            }
        }
        return null;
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
