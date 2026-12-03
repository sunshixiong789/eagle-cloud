package com.eagle.common.pressuretest;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.slf4j.MDC;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.regex.Pattern;

/**
 * 全链路灰度与压测流量识别过滤器。
 *
 * <p>读取请求头 {@code X-Eagle-Gray}（支持 {@code true} 及合法灰度标签如 {@code canary} / {@code v2}），
 * 写入 {@link PressureTestContext} 与日志 MDC（{@code gray}），请求结束时在 {@code finally} 块强制恢复与清理。
 *
 * @author eagle
 */
@Slf4j
public class PressureTestFilter extends OncePerRequestFilter {

    private static final int MAX_TAG_LENGTH = 64;
    private static final Pattern VALID_TAG = Pattern.compile("^[A-Za-z0-9._-]+$");

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String previousMdc = MDC.get(PressureTestContext.MDC_GRAY_KEY);
        try {
            String rawHeader = request.getHeader(PressureTestContext.PRESSURE_TEST_HEADER);
            String tag = sanitizeTag(rawHeader);
            if (tag != null) {
                PressureTestContext.setGrayTag(tag);
                MDC.put(PressureTestContext.MDC_GRAY_KEY, tag);
                log.debug("[GrayTraffic] tagged request gray={}, uri={}", tag, request.getRequestURI());
            } else if (rawHeader != null && !rawHeader.isBlank() && !"false".equalsIgnoreCase(rawHeader.trim())) {
                log.warn("[GrayTraffic] ignored invalid {} header on uri={}",
                        PressureTestContext.PRESSURE_TEST_HEADER, request.getRequestURI());
            }
            filterChain.doFilter(request, response);
        } finally {
            PressureTestContext.clear();
            if (previousMdc != null) {
                MDC.put(PressureTestContext.MDC_GRAY_KEY, previousMdc);
            } else {
                MDC.remove(PressureTestContext.MDC_GRAY_KEY);
            }
        }
    }

    private static @Nullable String sanitizeTag(@Nullable String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty() || "false".equalsIgnoreCase(trimmed) || trimmed.length() > MAX_TAG_LENGTH) {
            return null;
        }
        return VALID_TAG.matcher(trimmed).matches() ? trimmed : null;
    }
}
