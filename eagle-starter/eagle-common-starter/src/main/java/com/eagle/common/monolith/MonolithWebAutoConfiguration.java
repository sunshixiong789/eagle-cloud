package com.eagle.common.monolith;

import com.eagle.common.tenant.TenantHeaderValidationFilter;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.core.Ordered;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.filter.CorsFilter;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Locale;

/**
 * 单体模式（{@code eagle.deployment.mode=monolith}）通用 Web 入口自动装配。
 *
 * <p>在去掉 Gateway 后自动注册全局 CORS（含 {@code prod}/{@code staging} 安全 fail-fast 校验）、
 * 内部路径阻断（{@code /internal/**}、带前缀 {@code actuator}）以及可配置服务前缀剥离过滤器。
 */
@AutoConfiguration
@ConditionalOnClass({OncePerRequestFilter.class, HttpServletRequest.class, CorsFilter.class})
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnProperty(prefix = "eagle.deployment", name = "mode", havingValue = "monolith")
@EnableConfigurationProperties({MonolithCorsProperties.class, MonolithRoutingProperties.class})
@RequiredArgsConstructor
public class MonolithWebAutoConfiguration {

    private static final String PATH_PATTERN = "/**";
    private static final Profiles SECURE_PROFILES = Profiles.of("prod", "staging");

    private final MonolithCorsProperties corsProperties;
    private final Environment environment;

    /**
     * 注册全局 CORS 过滤器。
     *
     * @return CORS Filter 注册器
     */
    @Bean
    @ConditionalOnMissingBean(name = "monolithCorsFilter")
    public FilterRegistrationBean<CorsFilter> monolithCorsFilter() {
        assertSecureCorsInProd();

        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOriginPatterns(corsProperties.getAllowedOriginPatterns());
        config.setAllowedMethods(corsProperties.getAllowedMethods());
        config.setAllowedHeaders(corsProperties.getAllowedHeaders());
        config.setExposedHeaders(corsProperties.getExposedHeaders());
        config.setAllowCredentials(corsProperties.isAllowCredentials());
        config.setMaxAge(corsProperties.getMaxAge());

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration(PATH_PATTERN, config);

        FilterRegistrationBean<CorsFilter> registration = new FilterRegistrationBean<>(new CorsFilter(source));
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 1);
        registration.addUrlPatterns("/*");
        return registration;
    }

    /**
     * 注册内部路径阻断与基础安全响应头过滤器。
     *
     * @param objectMapperProvider Jackson 3 ObjectMapper 提供者
     * @return MonolithInternalPathBlockingFilter
     */
    @Bean
    @ConditionalOnMissingBean
    public MonolithInternalPathBlockingFilter monolithInternalPathBlockingFilter(
            ObjectProvider<ObjectMapper> objectMapperProvider) {
        return new MonolithInternalPathBlockingFilter(objectMapperProvider.getIfAvailable(ObjectMapper::new));
    }

    /**
     * 注册服务前缀剥离过滤器。
     *
     * @param routingProperties 路由前缀配置
     * @return MonolithPrefixStripFilter
     */
    @Bean
    @ConditionalOnMissingBean
    public MonolithPrefixStripFilter monolithPrefixStripFilter(MonolithRoutingProperties routingProperties) {
        return new MonolithPrefixStripFilter(routingProperties);
    }

    /**
     * 注册多租户入口请求头校验过滤器。
     *
     * @param objectMapperProvider Jackson 3 ObjectMapper 提供者
     * @return TenantHeaderValidationFilter
     */
    @Bean
    @ConditionalOnMissingBean
    public TenantHeaderValidationFilter monolithTenantHeaderValidationFilter(
            ObjectProvider<ObjectMapper> objectMapperProvider) {
        return new TenantHeaderValidationFilter(objectMapperProvider.getIfAvailable(ObjectMapper::new));
    }

    void assertSecureCorsInProd() {
        if (!environment.acceptsProfiles(SECURE_PROFILES) || !corsProperties.isAllowCredentials()) {
            return;
        }
        List<String> patterns = corsProperties.getAllowedOriginPatterns();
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
