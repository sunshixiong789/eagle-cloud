package com.eagle.monolith.config;

import com.eagle.auth.core.infrastructure.config.AuthWebSecurityConfig;
import com.eagle.auth.core.infrastructure.config.RememberMeProperties;
import com.eagle.auth.core.infrastructure.security.BlacklistAwareJwtDecoder;
import com.eagle.auth.core.infrastructure.security.LoginRateLimitFilter;
import com.eagle.common.constant.SecurityConstants;
import com.eagle.resource.server.config.EagleJwtAuthenticationConverter;
import com.eagle.resource.server.properties.ResourceServerProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.AutoConfigurationPackage;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.context.SecurityContextRepository;

import java.util.List;

/**
 * 单体聚合统一安全过滤链配置。
 *
 * <p>与 {@code OAuth2AuthorizationServerSecurityConfig}（{@code @Order(1)}）配合，
 * 接管除 OAuth2/OIDC 协议端点外的全部业务与静态资源请求：
 * <ul>
 *   <li>显式拒绝 {@code /internal/**}（内部通信已改为进程内直调，禁止外部 HTTP 触达）</li>
 *   <li>合并放行 Auth 公开入口（登录页/注册/重置/短信/微信回调）与 {@code eagle.resource-server.permit-paths}
 *       （如 {@code /ws-stomp/**}、{@code /actuator/health/**}）</li>
 *   <li>支持表单登录、RememberMe Cookie 与无状态 Bearer JWT 资源校验</li>
 * </ul>
 *
 * <p>同时通过 {@link AutoConfigurationPackage} 注册 {@code com.eagle.auth} 与
 * {@code com.eagle.system} 基础包，确保 Spring Data JPA 统一扫描全部实体与 Repository。
 */
@Configuration(proxyBeanMethods = false)
@AutoConfigurationPackage(basePackages = {"com.eagle.auth", "com.eagle.system"})
@RequiredArgsConstructor
public class MonolithSecurityConfig {

    private final LoginRateLimitFilter loginRateLimitFilter;

    /**
     * 单体应用兜底安全过滤链（{@code @Order(2)}）。
     *
     * @param http                       HttpSecurity
     * @param securityContextRepository  会话安全上下文仓库
     * @param jwtDecoder                 带黑名单校验的本地 JWT 解码器
     * @param jwtAuthenticationConverter JWT → EagleUser 转换器
     * @param userDetailsService         用户详情服务
     * @param rememberMeProperties       记住我配置
     * @param resourceServerProperties   资源服务器放行路径配置
     * @return SecurityFilterChain
     * @throws Exception Security 配置异常
     */
    @Bean
    @Order(2)
    public SecurityFilterChain monolithSecurityFilterChain(
            HttpSecurity http,
            SecurityContextRepository securityContextRepository,
            BlacklistAwareJwtDecoder jwtDecoder,
            EagleJwtAuthenticationConverter jwtAuthenticationConverter,
            UserDetailsService userDetailsService,
            RememberMeProperties rememberMeProperties,
            ResourceServerProperties resourceServerProperties) throws Exception {

        List<String> extraPermitPaths = resourceServerProperties.getPermitPaths();
        String[] extraPermits = extraPermitPaths != null
                ? extraPermitPaths.toArray(String[]::new)
                : new String[0];

        http
                .csrf(AbstractHttpConfigurer::disable)
                .securityContext(sc -> sc.securityContextRepository(securityContextRepository))
                .authorizeHttpRequests(authorize -> authorize
                        .requestMatchers("/internal/**").denyAll()
                        .requestMatchers(AuthWebSecurityConfig.FORM_LOGIN_PATHS).permitAll()
                        .requestMatchers(AuthWebSecurityConfig.BUSINESS_PUBLIC_PATHS).permitAll()
                        .requestMatchers(AuthWebSecurityConfig.INFRASTRUCTURE_PUBLIC_PATHS).permitAll()
                        .requestMatchers(extraPermits).permitAll()
                        .requestMatchers("/actuator/**").hasRole("admin")
                        .anyRequest().authenticated())
                .addFilterBefore(loginRateLimitFilter, UsernamePasswordAuthenticationFilter.class)
                .formLogin(form -> form.loginPage("/login").permitAll())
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
