package com.eagle.common.tenant;

import com.eagle.common.dto.ErrorResult;
import com.eagle.common.exception.AppException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.Ordered;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

/**
 * 入口租户请求头格式校验过滤器（Servlet）。
 *
 * <p>在多租户启用（{@link TenantRuntime#isEnabled()}）时，对外部传入的租户请求头
 * （{@link TenantRuntime#getHeaderName()}）执行安全字符集与保留字校验；格式非法或命中保留字时
 * 立即拦截并返回 HTTP 400（{@code 17001}），避免非法租户标识向下游扩散。
 *
 * <p>order = {@code HIGHEST_PRECEDENCE + 7}：在单体模式下位于 {@code MonolithPrefixStripFilter(+6)} 之后，
 * 在网关模式下位于 {@code RequestEnrichmentFilter(+5)} 与 {@code GatewayIpBlacklistFilter(+8)} 之间。
 */
@Slf4j
public class TenantHeaderValidationFilter extends OncePerRequestFilter implements Ordered {

    private final ObjectMapper objectMapper;

    @Autowired
    public TenantHeaderValidationFilter(ObjectMapper objectMapper) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    public TenantHeaderValidationFilter() {
        this(new ObjectMapper());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        if (!TenantRuntime.isEnabled()) {
            filterChain.doFilter(request, response);
            return;
        }

        String headerValue = request.getHeader(TenantRuntime.getHeaderName());
        if (headerValue != null && !headerValue.isBlank()) {
            try {
                TenantIdValidator.validate(headerValue.trim());
            } catch (AppException ex) {
                String path = request.getRequestURI();
                log.warn("Rejected invalid tenant header: path={}, remoteAddr={}, method={}",
                        path, request.getRemoteAddr(), request.getMethod());
                String message = ex.getMessage() != null
                        ? ex.getMessage()
                        : TenantContextErrorCode.TENANT_ID_INVALID.getDefaultMessage();
                ErrorResult errorResult = ErrorResult.of(
                        HttpStatus.BAD_REQUEST,
                        message,
                        TenantContextErrorCode.TENANT_ID_INVALID.getCode(),
                        path);
                response.setStatus(HttpStatus.BAD_REQUEST.value());
                response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                response.setCharacterEncoding(StandardCharsets.UTF_8.name());
                response.getWriter().write(objectMapper.writeValueAsString(errorResult));
                return;
            }
        }

        filterChain.doFilter(request, response);
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE + 7;
    }
}
