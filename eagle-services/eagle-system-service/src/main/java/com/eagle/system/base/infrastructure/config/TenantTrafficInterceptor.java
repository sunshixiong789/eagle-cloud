package com.eagle.system.base.infrastructure.config;

import com.eagle.common.dto.ErrorResult;
import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.common.tenant.TenantRuntime;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.AsyncHandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/** 只接受鉴权后解析的租户；按实例限流，异步移交和异常退出均释放名额。 */
@Component
@Slf4j
@EnableConfigurationProperties(TenantTrafficLimits.class)
class TenantTrafficInterceptor implements WebMvcConfigurer, AsyncHandlerInterceptor {

    private static final String LEASE = TenantTrafficInterceptor.class.getName();
    private final Map<String, Window> windows = new HashMap<>();
    private final TenantTrafficLimits limits;
    private final ObjectMapper mapper;
    private final LongSupplier monotonicSeconds;
    private long lastSweep;

    @Autowired
    TenantTrafficInterceptor(TenantTrafficLimits limits, ObjectMapper mapper) {
        this(limits, mapper, () -> TimeUnit.NANOSECONDS.toSeconds(System.nanoTime()));
    }

    TenantTrafficInterceptor(TenantTrafficLimits limits, ObjectMapper mapper, LongSupplier monotonicSeconds) {
        this.limits = limits;
        this.mapper = mapper;
        this.monotonicSeconds = monotonicSeconds;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this).excludePathPatterns("/actuator/**", "/error", "/internal/**");
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws IOException {
        String tenant = TenantContextHolder.getTenantId();
        if (!TenantRuntime.isEnabled() || tenant == null || tenant.isBlank() || TenantContextHolder.isIgnoreTenant()) {
            return true;
        }
        boolean export = request.getRequestURI().endsWith("/export");
        if (acquire(tenant, export, monotonicSeconds.getAsLong())) {
            request.setAttribute(LEASE, new Lease(tenant, export));
            return true;
        }
        response.setStatus(429);
        response.setHeader("Retry-After", "1");
        response.setContentType("application/json");
        mapper.writeValue(response.getOutputStream(), ErrorResult.of(HttpStatus.TOO_MANY_REQUESTS,
                "租户请求超过限额", 429, request.getRequestURI()));
        return false;
    }

    synchronized boolean acquire(String tenant, boolean export, long now) {
        if (lastSweep != now) {
            windows.values().removeIf(w -> w.active == 0 && w.second != now);
            lastSweep = now;
        }
        var window = windows.computeIfAbsent(tenant, ignored -> new Window());
        if (window.second != now) {
            window.second = now;
            window.requests = 0;
            window.warned = false;
        }
        if (window.requests >= limits.getRequestsPerSecond() || window.active >= limits.getConcurrent()
                || (export && window.exports >= limits.getExports())) {
            if (!window.warned) {
                log.warn("租户请求超过单实例预算 tenant={}, export={}", tenant, export);
                window.warned = true;
            }
            return false;
        }
        window.active++;
        window.requests++;
        if (export) {
            window.exports++;
        }
        return true;
    }

    @Override
    public void afterConcurrentHandlingStarted(HttpServletRequest request, HttpServletResponse response, Object handler) {
        release(request);
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler,
                                @Nullable Exception failure) {
        release(request);
    }

    private synchronized void release(HttpServletRequest request) {
        if (request.getAttribute(LEASE) instanceof Lease lease) {
            request.removeAttribute(LEASE);
            var window = java.util.Objects.requireNonNull(windows.get(lease.tenant()));
            window.active--;
            if (lease.export()) {
                window.exports--;
            }
        }
    }

    private record Lease(String tenant, boolean export) {}

    private static final class Window {
        private long second;
        private int active;
        private int exports;
        private int requests;
        private boolean warned;
    }
}
