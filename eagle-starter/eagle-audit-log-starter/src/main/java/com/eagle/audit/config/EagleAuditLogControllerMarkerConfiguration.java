package com.eagle.audit.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * {@link EnableEagleAuditLogController} 注解导入的标记配置。
 *
 * <p>仅注册 {@link Marker} Bean，由 {@link EagleAuditLogControllerAutoConfiguration}
 * 在 {@link EagleAuditLogJpaAutoConfiguration} 之后按 {@code @ConditionalOnBean(Marker.class)} 装配。
 *
 * @author eagle
 */
@Configuration(proxyBeanMethods = false)
public class EagleAuditLogControllerMarkerConfiguration {

    @Bean
    public Marker eagleAuditLogControllerMarker() {
        return new Marker();
    }

    /**
     * 审计日志查询 Controller 启用标记 Bean。
     */
    public static final class Marker {
    }
}
