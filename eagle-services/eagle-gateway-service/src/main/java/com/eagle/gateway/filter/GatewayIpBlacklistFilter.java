package com.eagle.gateway.filter;

import com.eagle.common.dto.ErrorResult;
import com.eagle.gateway.config.GatewayDynamicGovernanceService;
import com.eagle.gateway.config.GatewayGovernanceProperties;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.Ordered;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * 网关 IP 黑名单拦截过滤器（支持静态配置与 Redis 动态热更新）。
 *
 * <p>order = {@code HIGHEST_PRECEDENCE + 8}，位于 {@link RequestEnrichmentFilter}（{@code +5}，提取可信客户端 IP）
 * 之后、{@link InternalPathBlockingFilter}（{@code +10}）之前。
 *
 * @author eagle
 */
@Slf4j
@Component
public class GatewayIpBlacklistFilter extends OncePerRequestFilter implements Ordered {

    private final GatewayGovernanceProperties properties;
    private final GatewayDynamicGovernanceService governanceService;
    private final ObjectMapper objectMapper;
    private final AntPathMatcher pathMatcher = new AntPathMatcher();

    public GatewayIpBlacklistFilter(GatewayGovernanceProperties properties,
                                    GatewayDynamicGovernanceService governanceService,
                                    ObjectMapper objectMapper) {
        this.properties = properties;
        this.governanceService = governanceService;
        this.objectMapper = objectMapper;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        if (HttpMethod.OPTIONS.matches(request.getMethod())) {
            return true;
        }
        String path = request.getRequestURI();
        for (String pattern : properties.getBlacklistExcludePaths()) {
            if (pathMatcher.match(pattern, path)) {
                return true;
            }
        }
        return false;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String clientIp = resolveClientIp(request);
        if (governanceService.isIpBlocked(clientIp)) {
            String path = request.getRequestURI();
            log.warn("Gateway IP blacklist blocked request: clientIp={}, path={}, method={}",
                    clientIp, path, request.getMethod());
            ErrorResult body = ErrorResult.of(HttpStatus.FORBIDDEN, "请求已被拒绝", path);
            response.setStatus(HttpStatus.FORBIDDEN.value());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.getWriter().write(objectMapper.writeValueAsString(body));
            return;
        }
        filterChain.doFilter(request, response);
    }

    private static String resolveClientIp(HttpServletRequest request) {
        Object attr = request.getAttribute(RequestEnrichmentFilter.CLIENT_IP_ATTRIBUTE);
        if (attr instanceof String ip && !ip.isBlank()) {
            return ip;
        }
        String remoteAddr = request.getRemoteAddr();
        return remoteAddr != null && !remoteAddr.isBlank() ? remoteAddr : "unknown";
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE + 8;
    }
}
