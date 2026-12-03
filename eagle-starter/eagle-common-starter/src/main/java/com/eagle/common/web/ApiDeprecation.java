package com.eagle.common.web;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 标记已弃用的 REST 控制器或接口方法，用于统一注入 HTTP 弃用响应头与 OpenAPI 文档提示。
 *
 * <p>配合 {@link ApiDeprecationInterceptor} 自动输出 RFC 8594 / Deprecation 约定响应头：
 * <ul>
 *   <li>{@code Deprecation: true}</li>
 *   <li>{@code Sunset: <sunset>}（当 {@link #sunset()} 非空时，建议采用 HTTP-date 或 ISO 日期）</li>
 *   <li>{@code Link: <<replacement>>; rel="successor-version"}（当 {@link #replacement()} 非空时）</li>
 * </ul>
 */
@Target({ElementType.METHOD, ElementType.TYPE})
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface ApiDeprecation {

    /**
     * 开始弃用的版本号或日期说明（例如 {@code v1.2.0} 或 {@code 2026-12-01}）。
     */
    String since() default "";

    /**
     * 计划下线日期（RFC 8594 Sunset 值，例如 {@code Wed, 01 Jul 2026 00:00:00 GMT} 或 {@code 2026-07-01}）。
     */
    String sunset() default "";

    /**
     * 推荐替代接口路径（例如 {@code /api/v2/users}）。
     */
    String replacement() default "";

    /**
     * 弃用原因与迁移指引。
     */
    String reason() default "";
}
