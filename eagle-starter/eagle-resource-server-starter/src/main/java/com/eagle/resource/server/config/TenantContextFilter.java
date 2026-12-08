package com.eagle.resource.server.config;

import com.eagle.common.constant.SecurityConstants;
import com.eagle.common.dto.ErrorResult;
import com.eagle.common.exception.AppException;
import com.eagle.common.exception.ErrorCode;
import com.eagle.common.tenant.TenantContext;
import com.eagle.common.tenant.TenantContextErrorCode;
import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.common.tenant.TenantIdValidator;
import com.eagle.common.tenant.TenantRuntime;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

/**
 * 租户上下文绑定与恢复过滤器（挂载于 {@code BearerTokenAuthenticationFilter} 之后）。
 *
 * <p>基于当前认证主体与租户请求头绑定 {@link TenantContextHolder}：
 * <ul>
 *   <li>多租户关闭时直接透传，不写入租户上下文</li>
 *   <li>请求头非空但格式非法时返回 HTTP 400（错误码 {@code 17001}）</li>
 *   <li>用户令牌与请求头不一致时，仅在开启超管头覆盖且具备 {@code ROLE_super_admin} 时切换，
 *       否则返回 HTTP 403（错误码 {@code 17002}）</li>
 *   <li>内部服务令牌（{@code token_use=service}）采纳已校验的租户请求头；匿名或未绑定请求清空当前线程租户上下文</li>
 *   <li>请求结束在 {@code finally} 中按快照精确恢复外层 {@link TenantContextHolder}，防止线程复用或单体内部调用污染</li>
 * </ul>
 */
public class TenantContextFilter extends OncePerRequestFilter {

    private static final String SUPER_ADMIN_ROLE = "super_admin";

    private final ObjectMapper objectMapper;

    public TenantContextFilter(ObjectMapper objectMapper) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    public TenantContextFilter() {
        this(new ObjectMapper());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        TenantContext previous = TenantContextHolder.capture();
        try {
            if (!TenantRuntime.isEnabled()) {
                filterChain.doFilter(request, response);
                return;
            }
            String headerTenant;
            try {
                headerTenant = extractAndValidateHeader(request);
            } catch (AppException ex) {
                writeError(request, response, HttpStatus.BAD_REQUEST, ex.getErrorCode());
                return;
            }
            if (!bindTenantContext(request, response, headerTenant)) {
                return;
            }
            filterChain.doFilter(request, response);
        } finally {
            TenantContextHolder.restore(previous);
        }
    }

    private static @Nullable String extractAndValidateHeader(HttpServletRequest request) {
        String rawHeader = request.getHeader(TenantRuntime.getHeaderName());
        if (rawHeader == null || rawHeader.isBlank()) {
            return null;
        }
        return TenantIdValidator.validate(rawHeader);
    }

    private boolean bindTenantContext(HttpServletRequest request,
                                      HttpServletResponse response,
                                      @Nullable String headerTenant) throws IOException {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        TenantContextHolder.clear();

        if (auth instanceof EagleAuthentication eagleAuth && eagleAuth.isAuthenticated()) {
            String jwtTenant = eagleAuth.getPrincipal().getTenantId();
            if (headerTenant != null) {
                if (!headerTenant.equals(jwtTenant)) {
                    if (TenantRuntime.isAllowHeaderOverrideForSuperAdmin() && hasRole(eagleAuth, SUPER_ADMIN_ROLE)) {
                        TenantContextHolder.setTenantId(headerTenant);
                        return true;
                    }
                    writeError(request, response, HttpStatus.FORBIDDEN, TenantContextErrorCode.TENANT_HEADER_MISMATCH);
                    return false;
                }
                TenantContextHolder.setTenantId(jwtTenant);
                return true;
            }
            if (jwtTenant != null) {
                TenantContextHolder.setTenantId(jwtTenant);
            }
            return true;
        }

        if (isServiceToken(auth) && headerTenant != null) {
            TenantContextHolder.setTenantId(headerTenant);
        }
        return true;
    }

    private static boolean hasRole(Authentication auth, String role) {
        String roleWithPrefix = SecurityConstants.ROLE_START + role;
        return auth.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .filter(Objects::nonNull)
                .anyMatch(roleWithPrefix::equals);
    }

    private static boolean isServiceToken(@Nullable Authentication auth) {
        return auth instanceof JwtAuthenticationToken jwtAuth
                && jwtAuth.isAuthenticated()
                && SecurityConstants.SERVICE_TOKEN.equals(
                        jwtAuth.getToken().getClaimAsString(SecurityConstants.TOKEN_USE));
    }

    private void writeError(HttpServletRequest request,
                            HttpServletResponse response,
                            HttpStatus status,
                            ErrorCode errorCode) throws IOException {
        ErrorResult body = ErrorResult.of(
                status,
                errorCode.getMessage(request.getLocale()),
                errorCode.getCode(),
                request.getRequestURI());
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(objectMapper.writeValueAsString(body));
    }
}
