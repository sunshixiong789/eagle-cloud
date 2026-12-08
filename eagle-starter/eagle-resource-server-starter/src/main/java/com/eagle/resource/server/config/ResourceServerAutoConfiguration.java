package com.eagle.resource.server.config;

import com.eagle.resource.server.properties.ResourceServerProperties;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.security.access.hierarchicalroles.RoleHierarchy;
import org.springframework.security.access.hierarchicalroles.RoleHierarchyImpl;
import org.springframework.security.oauth2.jwt.Jwt;

/**
 * 资源服务器自动配置入口。
 *
 * <p>通过 Spring Boot SPI（{@code AutoConfiguration.imports}）引入即自动生效。
 *
 * <p>注册以下配置：
 * <ul>
 *   <li>{@link EagleJwtAuthenticationConverter} — JWT → {@link com.eagle.common.dto.EagleUser} 认证转换</li>
 *   <li>{@link ResourceServerSecurityConfig} — Servlet 无状态 OAuth2 JWT 安全过滤链</li>
 *   <li>{@link RoleHierarchy} 与 {@link EagleAuthorizationExpressions}（{@code @eagleAuthz}） — 角色层级与平台管理员表达式</li>
 * </ul>
 *
 * <p>OpenAPI / Swagger UI 集成统一由 {@code eagle-openapi-starter} 提供，
 * 缓存统一由 {@code eagle-redis-starter} 或应用自身配置，不再在本 starter 内部装配。
 *
 * @author eagle
 */
@AutoConfiguration
@ConditionalOnClass(Jwt.class)
@EnableConfigurationProperties(ResourceServerProperties.class)
@Import({
        EagleJwtAuthenticationConverter.class,
        ResourceServerSecurityConfig.class
})
public class ResourceServerAutoConfiguration {

    /**
     * 注册默认角色层级：{@code ROLE_super_admin > ROLE_admin > ROLE_user}。
     *
     * @return 角色层级实例
     */
    @Bean
    @ConditionalOnMissingBean(RoleHierarchy.class)
    public RoleHierarchy roleHierarchy() {
        return RoleHierarchyImpl.fromHierarchy("ROLE_super_admin > ROLE_admin\nROLE_admin > ROLE_user");
    }

    /**
     * 注册资源服务器 SpEL 权限表达式助手（Bean 名 {@code eagleAuthz}）。
     *
     * @return 授权表达式助手
     */
    @Bean("eagleAuthz")
    @ConditionalOnMissingBean(name = "eagleAuthz")
    public EagleAuthorizationExpressions eagleAuthz() {
        return new EagleAuthorizationExpressions();
    }
}
