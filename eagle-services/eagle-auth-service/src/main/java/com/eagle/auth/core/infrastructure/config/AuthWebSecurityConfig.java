package com.eagle.auth.core.infrastructure.config;

import com.eagle.auth.core.infrastructure.security.BlacklistAwareJwtDecoder;
import com.eagle.auth.core.infrastructure.security.LoginRateLimitFilter;
import com.eagle.common.constant.SecurityConstants;
import com.eagle.resource.server.config.EagleJwtAuthenticationConverter;
import com.eagle.resource.server.properties.ResourceServerProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.context.SecurityContextRepository;

/**
 * Business and web endpoint security for auth-service.
 */
@Configuration
@RequiredArgsConstructor
public class AuthWebSecurityConfig {

    /**
     * 表单登录入口（含 Thymeleaf 登录页）。
     */
    public static final String[] FORM_LOGIN_PATHS = {
            "/login", "/login/sms", SecurityConstants.AUTH_TOKEN
    };
    /**
     * 注册 / 密码找回 / 短信发送 / 微信扫码回调 等业务入口公开路径。
     *
     * <p>auth-service 使用自定义 SecurityFilterChain，不走
     * {@code eagle-resource-server-starter} 的自动 chain，因此 {@code eagle.resource-server.permit-paths}
     * 在此处不生效；公开路径以该常量为单一来源，避免散落在多处字符串。
     */
    public static final String[] BUSINESS_PUBLIC_PATHS = {
            "/accounts/register",
            "/accounts/password/reset",
            "/sms/code",
            "/sms/code/reset",
            "/login/reset-password",
            "/login/wechat/**",
            "/public/**"
    };
    /**
     * 静态资源 / Swagger / Actuator health 等基础设施公开路径。
     */
    public static final String[] INFRASTRUCTURE_PUBLIC_PATHS = {
            "/css/**", "/js/**", "/images/**", "/static/**", "/favicon.ico",
            "/swagger-ui.html", "/swagger-ui/**", "/v3/api-docs/**",
            "/swagger-resources/**", "/webjars/**",
            "/actuator/health", "/actuator/health/liveness", "/actuator/health/readiness"
    };
    private final LoginRateLimitFilter loginRateLimitFilter;

    @Bean
    @Order(2)
    public SecurityFilterChain defaultSecurityFilterChain(
            HttpSecurity http,
            SecurityContextRepository securityContextRepository,
            BlacklistAwareJwtDecoder jwtDecoder,
            EagleJwtAuthenticationConverter jwtAuthenticationConverter,
            UserDetailsService userDetailsService,
            RememberMeProperties rememberMeProperties,
            ObjectProvider<ResourceServerProperties> resourceServerPropertiesProvider,
            Environment environment) throws Exception {
        boolean monolith = "monolith".equalsIgnoreCase(environment.getProperty("eagle.deployment.mode"));
        ResourceServerProperties resourceServerProperties = resourceServerPropertiesProvider.getIfAvailable();
        String[] extraPermitPaths = resourceServerProperties == null
                ? new String[0]
                : resourceServerProperties.getPermitPaths().stream()
                        .filter(path -> path != null && !path.isBlank())
                        .toArray(String[]::new);

        http
                // JWT 无状态，必须禁用 CSRF
                .csrf(AbstractHttpConfigurer::disable)
                .securityContext(sc -> sc.securityContextRepository(securityContextRepository))
                .authorizeHttpRequests(authorize -> {
                    if (monolith) {
                        authorize.requestMatchers("/internal/**").denyAll();
                    }
                    if (extraPermitPaths.length > 0) {
                        authorize.requestMatchers(extraPermitPaths).permitAll();
                    }
                    authorize.requestMatchers(FORM_LOGIN_PATHS).permitAll()
                            .requestMatchers(BUSINESS_PUBLIC_PATHS).permitAll()
                            .requestMatchers(INFRASTRUCTURE_PUBLIC_PATHS).permitAll()
                            .requestMatchers("/actuator/**").hasRole("admin")
                            .anyRequest().authenticated();
                })
                .addFilterBefore(loginRateLimitFilter, UsernamePasswordAuthenticationFilter.class)
                .formLogin(form -> form.loginPage("/login").permitAll())
                // 登录页"记住我"勾选（input name="remember-me"，Spring 默认参数名）签发 hash-token Cookie：
                // 会话过期 / 关闭浏览器后由 RememberMeAuthenticationFilter 凭该 Cookie 自动重建认证态。
                // key 必须稳定且集群一致（详见 RememberMeProperties），否则 Cookie 互相无法校验 → 静默失效。
                .rememberMe(remember -> remember
                        .key(rememberMeProperties.getKey())
                        .userDetailsService(userDetailsService)
                        .tokenValiditySeconds((int) rememberMeProperties.getValidity().toSeconds()))
                .logout(logout -> logout.logoutSuccessUrl(SecurityConstants.TOKEN_LOGOUT).permitAll())
                .oauth2ResourceServer(oauth2 -> oauth2.jwt(jwt -> jwt
                        .decoder(jwtDecoder)
                        .jwtAuthenticationConverter(jwtAuthenticationConverter)));
        return http.build();
    }
}
