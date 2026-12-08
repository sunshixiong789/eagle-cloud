package com.eagle.common.monolith;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import org.jspecify.annotations.Nullable;
import org.springframework.core.Ordered;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;

/**
 * 单体模式服务前缀剥离过滤器（去网关部署时替代网关 {@code StripPrefix=1}）。
 */
public class MonolithPrefixStripFilter extends OncePerRequestFilter implements Ordered {

    private final MonolithRoutingProperties properties;

    public MonolithPrefixStripFilter(MonolithRoutingProperties properties) {
        this.properties = properties;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        if (!properties.isStripPrefixEnabled()) {
            filterChain.doFilter(request, response);
            return;
        }
        String matchedPrefix = findMatchingPrefix(request, properties.getStripPrefixes());
        if (matchedPrefix == null) {
            filterChain.doFilter(request, response);
            return;
        }
        filterChain.doFilter(new PrefixStrippedRequestWrapper(request, matchedPrefix), response);
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE + 6;
    }

    private static @Nullable String findMatchingPrefix(HttpServletRequest request,
                                                       @Nullable List<String> prefixes) {
        if (prefixes == null || prefixes.isEmpty()) {
            return null;
        }
        String pathWithinApp = stripContextPath(request.getRequestURI(), request.getContextPath());
        for (String rawPrefix : prefixes) {
            if (rawPrefix == null || rawPrefix.isBlank()) {
                continue;
            }
            String prefix = normalizePrefix(rawPrefix);
            if (pathWithinApp.equals(prefix) || pathWithinApp.startsWith(prefix + "/")) {
                return prefix;
            }
        }
        return null;
    }

    private static String normalizePrefix(String rawPrefix) {
        String trimmed = rawPrefix.trim();
        if (!trimmed.startsWith("/")) {
            trimmed = "/" + trimmed;
        }
        if (trimmed.length() > 1 && trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }

    private static String stripContextPath(@Nullable String uri, @Nullable String contextPath) {
        if (uri == null) {
            return "";
        }
        if (contextPath != null && !contextPath.isEmpty() && uri.startsWith(contextPath)) {
            return uri.substring(contextPath.length());
        }
        return uri;
    }

    private static String stripPrefixFromPath(String path, String prefix) {
        if (path.equals(prefix)) {
            return "/";
        }
        if (path.startsWith(prefix + "/")) {
            return path.substring(prefix.length());
        }
        return path;
    }

    private static final class PrefixStrippedRequestWrapper extends HttpServletRequestWrapper {

        private final String strippedRequestUri;
        private final String strippedServletPath;
        private final @Nullable String strippedPathInfo;

        private PrefixStrippedRequestWrapper(HttpServletRequest request, String prefix) {
            super(request);
            String contextPath = request.getContextPath() != null ? request.getContextPath() : "";
            String pathWithinApp = stripContextPath(request.getRequestURI(), contextPath);
            String strippedWithinApp = stripPrefixFromPath(pathWithinApp, prefix);
            this.strippedRequestUri = contextPath + strippedWithinApp;

            String originalServletPath = request.getServletPath();
            if (originalServletPath == null || originalServletPath.isEmpty()) {
                this.strippedServletPath = "";
            } else {
                this.strippedServletPath = stripPrefixFromPath(originalServletPath, prefix);
            }

            String originalPathInfo = request.getPathInfo();
            this.strippedPathInfo = originalPathInfo != null
                    ? stripPrefixFromPath(originalPathInfo, prefix)
                    : null;
        }

        @Override
        public String getRequestURI() {
            return strippedRequestUri;
        }

        @Override
        public String getServletPath() {
            return strippedServletPath;
        }

        @Override
        public @Nullable String getPathInfo() {
            return strippedPathInfo;
        }

        @Override
        public StringBuffer getRequestURL() {
            StringBuffer original = super.getRequestURL();
            String rawUri = super.getRequestURI();
            if (rawUri != null && !rawUri.isEmpty()) {
                int idx = original.lastIndexOf(rawUri);
                if (idx >= 0) {
                    StringBuffer rewritten = new StringBuffer(original.substring(0, idx));
                    rewritten.append(strippedRequestUri);
                    return rewritten;
                }
            }
            return original;
        }
    }
}
