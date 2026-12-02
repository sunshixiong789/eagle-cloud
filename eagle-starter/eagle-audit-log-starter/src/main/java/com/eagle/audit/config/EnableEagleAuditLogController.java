package com.eagle.audit.config;

import org.springframework.context.annotation.Import;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 启用审计日志分页与详情查询接口（{@code /audit-logs}）。
 *
 * <p>标注在应用主类或任意 {@code @Configuration} 类上即可暴露 {@code AuditLogController}；
 * 默认不暴露，避免业务微服务无意间对外开放审计查询端点。
 * 查询接口所需角色仍由 {@code eagle.audit-log.permit-role}（默认 {@code admin}）控制。
 *
 * @author eagle
 * @see EagleAuditLogControllerAutoConfiguration
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@Import(EagleAuditLogControllerMarkerConfiguration.class)
public @interface EnableEagleAuditLogController {
}
