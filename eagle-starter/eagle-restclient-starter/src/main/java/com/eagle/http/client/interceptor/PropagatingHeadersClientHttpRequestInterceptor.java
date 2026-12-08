package com.eagle.http.client.interceptor;

import com.eagle.common.constant.SecurityConstants;
import com.eagle.common.http.HttpClientProperties;
import com.eagle.common.pressuretest.PressureTestContext;
import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.common.tenant.TenantIdValidator;
import com.eagle.common.tenant.TenantRuntime;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpRequest;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.util.ClassUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.io.IOException;
import java.util.List;

/**
 * RestClient 请求拦截器：透传入站请求 Header 与压测标记。
 *
 * @author eagle
 */
@Slf4j
public class PropagatingHeadersClientHttpRequestInterceptor implements ClientHttpRequestInterceptor {

    private static final boolean RESOURCE_SERVER_PRESENT = ClassUtils.isPresent(
            "org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken",
            PropagatingHeadersClientHttpRequestInterceptor.class.getClassLoader());

    private final List<String> propagatedHeaders;
    private final boolean pressureTestHeaderEnabled;

    public PropagatingHeadersClientHttpRequestInterceptor() {
        this(new HttpClientProperties());
    }

    public PropagatingHeadersClientHttpRequestInterceptor(HttpClientProperties properties) {
        this(List.copyOf(properties.getPropagatedHeaders()), properties.isPressureTestHeaderEnabled());
    }

    private PropagatingHeadersClientHttpRequestInterceptor(List<String> propagatedHeaders,
                                                         boolean pressureTestHeaderEnabled) {
        this.propagatedHeaders = propagatedHeaders;
        this.pressureTestHeaderEnabled = pressureTestHeaderEnabled;
    }

    public PropagatingHeadersClientHttpRequestInterceptor withoutAuthorization() {
        return new PropagatingHeadersClientHttpRequestInterceptor(propagatedHeaders.stream()
                .filter(header -> !HttpHeaders.AUTHORIZATION.equalsIgnoreCase(header))
                .toList(), pressureTestHeaderEnabled);
    }

    @Override
    public ClientHttpResponse intercept(HttpRequest request, byte[] body, ClientHttpRequestExecution execution)
            throws IOException {
        String grayTag = PressureTestContext.getGrayTag();
        if (pressureTestHeaderEnabled && grayTag != null) {
            request.getHeaders().set(PressureTestContext.PRESSURE_TEST_HEADER, grayTag);
        }

        HttpServletRequest inbound = getCurrentRequest();
        if (inbound != null) {
            for (String headerName : propagatedHeaders) {
                if (HttpHeaders.AUTHORIZATION.equalsIgnoreCase(headerName)
                        && RESOURCE_SERVER_PRESENT && MachineAuthentication.isCurrent()) {
                    continue;
                }
                String value = inbound.getHeader(headerName);
                if (value != null) {
                    request.getHeaders().set(headerName, value);
                    log.debug("HTTP header propagated: {}", headerName);
                }
            }
        }

        if (TenantRuntime.isEnabled()) {
            String tenantHeader = TenantRuntime.getHeaderName();
            String currentTenant = TenantContextHolder.getTenantId();
            if (!TenantContextHolder.isIgnoreTenant() && currentTenant != null && TenantIdValidator.isValid(currentTenant)) {
                request.getHeaders().set(tenantHeader, currentTenant);
            } else {
                // 忽略租户隔离或未绑定租户时显式剥离入站拷贝头，防止旧租户上下文泄漏到下游。
                request.getHeaders().remove(tenantHeader);
            }
        }

        return execution.execute(request, body);
    }

    // 普通 RestClient 可单独使用，资源服务器认证类型只在该模块存在时加载。
    private static class MachineAuthentication {
        static boolean isCurrent() {
            var current = SecurityContextHolder.getContext().getAuthentication();
            return current instanceof JwtAuthenticationToken jwt && jwt.isAuthenticated()
                    && SecurityConstants.SERVICE_TOKEN.equals(jwt.getTokenAttributes().get(SecurityConstants.TOKEN_USE));
        }
    }

    private @Nullable HttpServletRequest getCurrentRequest() {
        ServletRequestAttributes attrs =
                (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
        return attrs != null ? attrs.getRequest() : null;
    }
}
