package com.eagle.auth.core.infrastructure.config;

import com.eagle.auth.core.infrastructure.security.BlacklistAwareJwtDecoder;
import com.eagle.auth.core.infrastructure.security.LoginRateLimitFilter;
import com.eagle.common.constant.SecurityConstants;
import com.eagle.common.tenant.TenantRuntime;
import com.eagle.resource.server.config.EagleJwtAuthenticationConverter;
import com.eagle.resource.server.config.TenantContextFilter;
import com.eagle.resource.server.properties.ResourceServerProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.context.SecurityContextRepository;
import tools.jackson.databind.ObjectMapper;

import java.util.Objects;

/**
 * Business and web endpoint security for auth-service.
 */
@Configuration
@RequiredArgsConstructor
public class AuthWebSecurityConfig {

    private static final String ROLE_SUPER_ADMIN = SecurityConstants.ROLE_START + "super_admin";
    private static final String ROLE_ADMIN = SecurityConstants.ROLE_START + "admin";

    /**
     * 表单登录入口（含 Thymeleaf 登录页）。
     */
    public static final String[] FORM_LOGIN_PATHS = {
            "/login", "/login/sms", SecurityConstants.AUTH_TOKEN
    };
    /**
     * 注册 / 密码找回 / 短信发送 / 微信扫码回调 等业务入口公开路径。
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
            ObjectProvider<ObjectMapper> objectMapperProvider,
            Environment environment) throws Exception {
        boolean monolith = "monolith".equalsIgnoreCase(environment.getProperty("eagle.deployment.mode"));
        ResourceServerProperties resourceServerProperties = resourceServerPropertiesProvider.getIfAvailable();
        String[] extraPermitPaths = resourceServerProperties == null
                ? new String[0]
                : resourceServerProperties.getPermitPaths().stream()
                        .filter(path -> path != null && !path.isBlank())
                        .toArray(String[]::new);
        TenantContextFilter tenantContextFilter = new TenantContextFilter(
                objectMapperProvider.getIfAvailable(ObjectMapper::new));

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
                            .requestMatchers("/actuator/**").access(platformAdminAuthorizationManager())
                            .anyRequest().authenticated();
                })
                .addFilterBefore(loginRateLimitFilter, UsernamePasswordAuthenticationFilter.class)
                .formLogin(form -> form.loginPage("/login").permitAll())
                .rememberMe(remember -> remember
                        .key(rememberMeProperties.getKey())
                        .userDetailsService(userDetailsService)
                        .tokenValiditySeconds((int) rememberMeProperties.getValidity().toSeconds()))
                .logout(logout -> logout.logoutSuccessUrl(SecurityConstants.TOKEN_LOGOUT).permitAll())
                .oauth2ResourceServer(oauth2 -> oauth2.jwt(jwt -> jwt
                        .decoder(jwtDecoder)
                        .jwtAuthenticationConverter(jwtAuthenticationConverter)))
                .addFilterAfter(tenantContextFilter, BearerTokenAuthenticationFilter.class);
        return http.build();
    }

    private static AuthorizationManager<RequestAuthorizationContext> platformAdminAuthorizationManager() {
        return (authenticationSupplier, context) -> {
            Authentication auth = authenticationSupplier.get();
            if (auth == null || !auth.isAuthenticated() || auth instanceof AnonymousAuthenticationToken) {
                return new AuthorizationDecision(false);
            }
            boolean allowed = TenantRuntime.isEnabled()
                    ? hasAuthority(auth, ROLE_SUPER_ADMIN)
                    : hasAuthority(auth, ROLE_SUPER_ADMIN) || hasAuthority(auth, ROLE_ADMIN);
            return new AuthorizationDecision(allowed);
        };
    }

    private static boolean hasAuthority(Authentication auth, String authority) {
        return auth.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .filter(Objects::nonNull)
                .anyMatch(authority::equals);
    }
}
