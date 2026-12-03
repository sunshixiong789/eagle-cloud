package com.eagle.common.web;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Servlet API 版本与弃用治理自动配置。
 *
 * <p>向 Spring MVC 注册 {@link ApiDeprecationInterceptor}，使所有标记 {@link ApiDeprecation}
 * 或 {@link Deprecated} 的接口自动返回 {@code Deprecation} / {@code Sunset} / {@code Link} 响应头。
 */
@AutoConfiguration
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnClass({WebMvcConfigurer.class, HandlerInterceptor.class})
public class ApiGovernanceAutoConfiguration implements WebMvcConfigurer {

    /**
     * 注册接口弃用响应头拦截器。
     */
    @Bean
    @ConditionalOnMissingBean
    public ApiDeprecationInterceptor apiDeprecationInterceptor() {
        return new ApiDeprecationInterceptor();
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(apiDeprecationInterceptor());
    }
}
