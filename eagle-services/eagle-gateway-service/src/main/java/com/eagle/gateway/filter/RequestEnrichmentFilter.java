package com.eagle.gateway.filter;

import com.eagle.common.dto.ErrorResult;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.slf4j.MDC;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cloud.gateway.server.mvc.config.GatewayMvcProperties;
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
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * 请求增强过滤器：注入 Request ID、基于可信代理提取真实客户端 IP，并设置基础安全响应头（Servlet）。
 *
 * <p>order = {@code HIGHEST_PRECEDENCE + 5}，紧随 {@code RequestIdMdcFilter} 与 {@code CorsFilter}
 * 之后执行，确保后续过滤器、限流器、下游代理请求与全局异常处理器都能拿到一致的 {@code requestId} 与 {@code clientIp}。
 *
 * @author eagle
 */
@Slf4j
@Component
public class RequestEnrichmentFilter extends OncePerRequestFilter implements Ordered {

    public static final String REQUEST_ID_HEADER = "X-Request-Id";
    public static final String REAL_IP_HEADER = "X-Real-IP";
    public static final String FORWARDED_FOR_HEADER = "X-Forwarded-For";
    public static final String REQUEST_ID_ATTRIBUTE = "eagle.requestId";
    public static final String CLIENT_IP_ATTRIBUTE = "eagle.clientIp";

    private static final String HEADER_X_CONTENT_TYPE_OPTIONS = "X-Content-Type-Options";
    private static final String HEADER_X_FRAME_OPTIONS = "X-Frame-Options";
    private static final String HEADER_REFERRER_POLICY = "Referrer-Policy";
    private static final Pattern SAFE_REQUEST_ID = Pattern.compile("[a-zA-Z0-9._:-]{1,128}");

    private final @Nullable Pattern trustedProxiesPattern;

    @Autowired
    public RequestEnrichmentFilter(ObjectProvider<GatewayMvcProperties> gatewayMvcPropertiesProvider) {
        this(resolvePatternString(gatewayMvcPropertiesProvider.getIfAvailable()));
    }

    RequestEnrichmentFilter(@Nullable String trustedProxiesRegex) {
        this.trustedProxiesPattern = compileTrustedProxiesPattern(trustedProxiesRegex);
    }

    private static @Nullable String resolvePatternString(@Nullable GatewayMvcProperties properties) {
        return properties != null ? properties.getTrustedProxies() : null;
    }

    private static @Nullable Pattern compileTrustedProxiesPattern(@Nullable String regex) {
        if (regex == null || regex.isBlank()) {
            return null;
        }
        try {
            return Pattern.compile(regex);
        } catch (PatternSyntaxException ex) {
            log.warn("Invalid gateway trusted-proxies regex '{}', fallback to direct remoteAddr only", regex, ex);
            return null;
        }
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String requestId = resolveRequestId(request);
        String clientIp = resolveClientIp(request);

        request.setAttribute(REQUEST_ID_ATTRIBUTE, requestId);
        request.setAttribute(CLIENT_IP_ATTRIBUTE, clientIp);

        // 确保响应头 X-Request-Id 最终为单一值（把下游代理回写的 addHeader 转为覆盖语义）
        response.setHeader(REQUEST_ID_HEADER, requestId);
        applyDefaultSecurityHeaders(response);

        HttpServletRequest wrappedRequest = new EnrichedRequestWrapper(request, requestId, clientIp);
        HttpServletResponse wrappedResponse = new SingleRequestIdResponseWrapper(response);
        filterChain.doFilter(wrappedRequest, wrappedResponse);
    }

    private void applyDefaultSecurityHeaders(HttpServletResponse response) {
        setHeaderIfAbsent(response, HEADER_X_CONTENT_TYPE_OPTIONS, "nosniff");
        setHeaderIfAbsent(response, HEADER_X_FRAME_OPTIONS, "SAMEORIGIN");
        setHeaderIfAbsent(response, HEADER_REFERRER_POLICY, "strict-origin-when-cross-origin");
    }

    private void setHeaderIfAbsent(HttpServletResponse response, String name, String value) {
        if (!response.containsHeader(name)) {
            response.setHeader(name, value);
        }
    }

    private String resolveRequestId(HttpServletRequest request) {
        String mdcRequestId = MDC.get(ErrorResult.MDC_REQUEST_ID);
        if (mdcRequestId != null && SAFE_REQUEST_ID.matcher(mdcRequestId).matches()) {
            return mdcRequestId;
        }
        String upstream = request.getHeader(REQUEST_ID_HEADER);
        if (upstream != null && SAFE_REQUEST_ID.matcher(upstream).matches()) {
            return upstream;
        }
        return UUID.randomUUID().toString();
    }

    /**
     * 解析真实客户端 IP：仅当直连远端匹配 {@code trusted-proxies} 时才采纳代理头，防止客户端伪造 IP。
     */
    String resolveClientIp(HttpServletRequest request) {
        String remoteAddr = request.getRemoteAddr();
        String safeRemote = (remoteAddr != null && !remoteAddr.isBlank()) ? remoteAddr.trim() : "unknown";
        if (!isTrustedProxy(safeRemote)) {
            return safeRemote;
        }

        String xff = request.getHeader(FORWARDED_FOR_HEADER);
        if (xff != null && !xff.isBlank()) {
            String[] hops = xff.split(",");
            String leftmostValid = null;
            for (int i = hops.length - 1; i >= 0; i--) {
                String hop = hops[i].trim();
                if (hop.isEmpty() || "unknown".equalsIgnoreCase(hop)) {
                    continue;
                }
                leftmostValid = hop;
                if (!isTrustedProxy(hop)) {
                    return hop;
                }
            }
            if (leftmostValid != null) {
                return leftmostValid;
            }
        }

        String upstreamRealIp = request.getHeader(REAL_IP_HEADER);
        if (upstreamRealIp != null && !upstreamRealIp.isBlank() && !"unknown".equalsIgnoreCase(upstreamRealIp.trim())) {
            return upstreamRealIp.trim();
        }
        return safeRemote;
    }

    private boolean isTrustedProxy(String ip) {
        if (trustedProxiesPattern == null || ip.isBlank() || "unknown".equalsIgnoreCase(ip)) {
            return false;
        }
        return trustedProxiesPattern.matcher(ip).matches();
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
