package com.eagle.common.web;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.jspecify.annotations.Nullable;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * 为标记了 {@link ApiDeprecation} 或标准 {@link Deprecated} 的接口自动写入 HTTP 弃用治理响应头。
 *
 * <p>响应头规范：
 * <ul>
 *   <li>{@code Deprecation: true}</li>
 *   <li>{@code Sunset: <sunset>}（配置 {@link ApiDeprecation#sunset()} 时写入）</li>
 *   <li>{@code Link: <replacement>; rel="successor-version"}（配置 {@link ApiDeprecation#replacement()} 时写入）</li>
 * </ul>
 */
public class ApiDeprecationInterceptor implements HandlerInterceptor {

    public static final String HEADER_DEPRECATION = "Deprecation";
    public static final String HEADER_SUNSET = "Sunset";
    public static final String HEADER_LINK = "Link";

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!(handler instanceof HandlerMethod handlerMethod)) {
            return true;
        }

        ApiDeprecation apiDeprecation = resolveApiDeprecation(handlerMethod);
        if (apiDeprecation != null) {
            response.setHeader(HEADER_DEPRECATION, "true");
            if (!apiDeprecation.sunset().isBlank()) {
                response.setHeader(HEADER_SUNSET, apiDeprecation.sunset().trim());
            }
            if (!apiDeprecation.replacement().isBlank()) {
                response.setHeader(HEADER_LINK, "<" + apiDeprecation.replacement().trim() + ">; rel=\"successor-version\"");
            }
            return true;
        }

        if (isJavaDeprecated(handlerMethod)) {
            response.setHeader(HEADER_DEPRECATION, "true");
        }
        return true;
    }

    private static @Nullable ApiDeprecation resolveApiDeprecation(HandlerMethod handlerMethod) {
        ApiDeprecation methodAnnotation = AnnotatedElementUtils.findMergedAnnotation(
                handlerMethod.getMethod(), ApiDeprecation.class);
        if (methodAnnotation != null) {
            return methodAnnotation;
        }
        return AnnotatedElementUtils.findMergedAnnotation(handlerMethod.getBeanType(), ApiDeprecation.class);
    }

    private static boolean isJavaDeprecated(HandlerMethod handlerMethod) {
        return AnnotatedElementUtils.hasAnnotation(handlerMethod.getMethod(), Deprecated.class)
                || AnnotatedElementUtils.hasAnnotation(handlerMethod.getBeanType(), Deprecated.class);
    }
}
