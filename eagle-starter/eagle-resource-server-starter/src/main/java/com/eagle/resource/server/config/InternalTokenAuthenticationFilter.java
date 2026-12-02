package com.eagle.resource.server.config;

import com.eagle.common.constant.SecurityConstants;
import com.eagle.resource.server.properties.ResourceServerProperties;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.jspecify.annotations.NonNull;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.preauth.PreAuthenticatedAuthenticationToken;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * 服务间 {@code /internal/**} 接口零信任共享令牌校验过滤器。
 *
 * <p>当配置了 {@code eagle.resource-server.internal-token} 时：
 * <ul>
 *   <li>校验请求头 {@code X-Internal-Token}（常量时间比较防时序攻击）</li>
 *   <li>校验失败直接返回 403 JSON 响应</li>
 *   <li>校验通过写入含 {@code SCOPE_internal} 权限的认证态</li>
 * </ul>
 *
 * @author eagle
 */
public class InternalTokenAuthenticationFilter extends OncePerRequestFilter {

    private static final String FORBIDDEN_BODY =
            "{\"status\":403,\"error\":\"Forbidden\",\"message\":\"invalid internal service token\"}";

    private final byte[] expectedTokenBytes;
    private final boolean enabled;

    public InternalTokenAuthenticationFilter(ResourceServerProperties properties) {
        String token = properties.getInternalToken();
        if (StringUtils.hasText(token)) {
            this.expectedTokenBytes = token.trim().getBytes(StandardCharsets.UTF_8);
            this.enabled = true;
        } else {
            this.expectedTokenBytes = new byte[0];
            this.enabled = false;
        }
    }

    @Override
    protected boolean shouldNotFilter(@NonNull HttpServletRequest request) {
        if (!enabled) {
            return true;
        }
        String path = request.getServletPath();
        if (!StringUtils.hasText(path)) {
            path = request.getRequestURI();
        }
        return !(path.startsWith("/internal/") || "/internal".equals(path));
    }

    @Override
    protected void doFilterInternal(
            @NonNull HttpServletRequest request,
            @NonNull HttpServletResponse response,
            @NonNull FilterChain filterChain) throws ServletException, IOException {
        String actual = request.getHeader(SecurityConstants.INTERNAL_TOKEN_HEADER);
        if (!StringUtils.hasText(actual)
                || !MessageDigest.isEqual(expectedTokenBytes, actual.getBytes(StandardCharsets.UTF_8))) {
            response.setStatus(HttpStatus.FORBIDDEN.value());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.getWriter().write(FORBIDDEN_BODY);
            return;
        }

        PreAuthenticatedAuthenticationToken auth = new PreAuthenticatedAuthenticationToken(
                "internal-service",
                null,
                AuthorityUtils.createAuthorityList(SecurityConstants.INTERNAL_SCOPE_AUTHORITY));
        SecurityContextHolder.getContext().setAuthentication(auth);
        filterChain.doFilter(request, response);
    }
}
