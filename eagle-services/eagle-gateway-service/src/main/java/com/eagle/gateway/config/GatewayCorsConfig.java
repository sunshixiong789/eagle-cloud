package com.eagle.gateway.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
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

/**
 * 网关 CORS 单点装配（Servlet {@link CorsFilter}）。
 *
 * <p>所有可调字段由 {@link GatewayCorsProperties} 承载（前缀 {@code eagle.gateway.cors}）。
 *
 * <p><strong>fail-fast 校验</strong>: 在 {@code prod} / {@code staging} profile 下,
 * {@code allowCredentials=true} 时 {@code allowedOriginPatterns} 不允许包含 {@code "*"} ——
 * 这是 OWASP 与安全基线的红线(允许任意源 + 携带凭证 = CSRF + 数据泄漏)。
 * 违规直接抛 {@link IllegalStateException} 启动失败,而不是上线后悄悄破防。
 *
 * @author eagle
 */
@Slf4j
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(GatewayCorsProperties.class)
@RequiredArgsConstructor
public class GatewayCorsConfig {

    private static final String PATH_PATTERN = "/**";

    /** 强约束 fail-fast 适用 profile;dev/local/test 仍允许 *(便于本地联调)。 */
    private static final Profiles SECURE_PROFILES = Profiles.of("prod", "staging");

    private final GatewayCorsProperties properties;
    private final Environment environment;

    @Bean
    public FilterRegistrationBean<CorsFilter> corsFilter() {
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

    /**
     * 启动期校验:prod / staging 不允许 {@code allowCredentials=true} 与 {@code allowedOriginPatterns=*} 共存。
     * <p>包级可见以便单元测试直接断言。
     */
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
                    "CORS 配置非法: prod/staging 环境下 allowCredentials=true 时 "
                            + "allowedOriginPatterns 不能为空 (违反安全基线)");
        }
        for (String pattern : patterns) {
            if (pattern == null || pattern.isBlank()) {
                throw new IllegalStateException(
                        "CORS 配置非法: prod/staging 环境下 allowCredentials=true 时 "
                                + "allowedOriginPatterns 不允许包含空白项. 当前 patterns=" + patterns);
            }
            String normalized = pattern.trim().toLowerCase(java.util.Locale.ROOT);
            if ("*".equals(normalized)
                    || "http://*".equals(normalized)
                    || "https://*".equals(normalized)
                    || "*://*".equals(normalized)) {
                throw new IllegalStateException(
                        "CORS 配置非法: prod/staging 环境下 allowCredentials=true 时禁止 "
                                + "allowedOriginPatterns 含 '*' 或全网通配 (违反安全基线). "
                                + "当前 patterns=" + patterns);
            }
        }
    }
}
