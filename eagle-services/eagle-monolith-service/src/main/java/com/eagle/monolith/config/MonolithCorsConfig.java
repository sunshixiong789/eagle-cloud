package com.eagle.monolith.config;

import lombok.RequiredArgsConstructor;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.filter.CorsFilter;

import java.util.List;
import java.util.Locale;

/**
 * 单体模式全局 CORS 装配（替代原网关层 {@code GatewayCorsConfig}）。
 *
 * <p>在 {@code prod} / {@code staging} 环境强制执行 fail-fast 校验：
 * {@code allowCredentials=true} 时禁止 {@code allowedOriginPatterns} 含通配符 {@code *}。
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(MonolithCorsProperties.class)
@RequiredArgsConstructor
public class MonolithCorsConfig {

    private static final String PATH_PATTERN = "/**";
    private static final Profiles SECURE_PROFILES = Profiles.of("prod", "staging");

    private final MonolithCorsProperties properties;
    private final Environment environment;

    /**
     * 注册优先级高于前缀剥离与安全过滤链的全局 {@link CorsFilter}。
     *
     * @return CORS Filter 注册器
     */
    @Bean
    public FilterRegistrationBean<CorsFilter> monolithCorsFilter() {
        assertSecureCorsInProd();

        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOriginPatterns(properties.getAllowedOriginPatterns());
        config.setAllowedMethods(properties.getAllowedMethods());
        config.setAllowedHeaders(properties.getAllowedHeaders());
        config.setExposedHeaders(properties.getExposedHeaders());
        config.setAllowCredentials(properties.isAllowCredentials());
        config.setMaxAge(properties.getMaxAge());

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration(PATH_PATTERN, config);

        FilterRegistrationBean<CorsFilter> registration = new FilterRegistrationBean<>(new CorsFilter(source));
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 1);
        registration.addUrlPatterns("/*");
        return registration;
    }

    void assertSecureCorsInProd() {
        if (!environment.acceptsProfiles(SECURE_PROFILES)) {
            return;
        }
        if (!properties.isAllowCredentials()) {
            return;
        }
        List<String> patterns = properties.getAllowedOriginPatterns();
        if (patterns == null || patterns.isEmpty()) {
            throw new IllegalStateException(
                    "CORS 配置非法: prod/staging 环境下 allowCredentials=true 时 allowedOriginPatterns 不能为空");
        }
        for (String pattern : patterns) {
            if (pattern == null || pattern.isBlank()) {
                throw new IllegalStateException(
                        "CORS 配置非法: prod/staging 环境下 allowCredentials=true 时 allowedOriginPatterns 不允许包含空白项");
            }
            String normalized = pattern.trim().toLowerCase(Locale.ROOT);
            if ("*".equals(normalized)
                    || "http://*".equals(normalized)
                    || "https://*".equals(normalized)
                    || "*://*".equals(normalized)) {
                throw new IllegalStateException(
                        "CORS 配置非法: prod/staging 环境下 allowCredentials=true 时禁止 allowedOriginPatterns 含 '*'");
            }
        }
    }
}
