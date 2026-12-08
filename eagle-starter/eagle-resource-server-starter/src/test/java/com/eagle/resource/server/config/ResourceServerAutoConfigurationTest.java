package com.eagle.resource.server.config;

import com.eagle.common.tenant.TenantProperties;
import com.eagle.common.tenant.TenantRuntime;
import com.eagle.resource.server.properties.ResourceServerProperties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.security.oauth2.server.resource.autoconfigure.OAuth2ResourceServerAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.security.access.hierarchicalroles.RoleHierarchy;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.JwtDecoder;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link ResourceServerAutoConfiguration} 与 {@link TokenBlacklistAutoConfiguration} 自动配置测试。
 */
@DisplayName("ResourceServerAutoConfiguration")
class ResourceServerAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    ResourceServerAutoConfiguration.class,
                    TokenBlacklistAutoConfiguration.class));

    @AfterEach
    void tearDown() {
        TenantRuntime.reset();
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("注册 EagleJwtAuthenticationConverter 并绑定 permit-paths 属性")
    void shouldRegisterConverterAndBindProperties() {
        contextRunner
                .withPropertyValues(
                        "eagle.resource-server.permit-paths[0]=/sms/code",
                        "eagle.resource-server.permit-paths[1]=/auth/refresh")
                .run(context -> {
                    assertThat(context)
                            .hasSingleBean(EagleJwtAuthenticationConverter.class)
                            .hasSingleBean(ResourceServerProperties.class);
                    ResourceServerProperties props = context.getBean(ResourceServerProperties.class);
                    assertThat(props.getPermitPaths()).containsExactly("/sms/code", "/auth/refresh");
                });
    }

    @Test
    @DisplayName("存在 jwtDecoder Bean 时无需开关即自动增强为 BlacklistCheckingJwtDecoder")
    void shouldWrapJwtDecoderWithBlacklistCheckerAutomatically() {
        JwtDecoder mockDecoder = Mockito.mock(JwtDecoder.class);
        contextRunner
                .withBean("jwtDecoder", JwtDecoder.class, () -> mockDecoder)
                .run(context -> {
                    assertThat(context).hasSingleBean(JwtDecoder.class);
                    assertThat(context.getBean("jwtDecoder", JwtDecoder.class))
                            .isInstanceOf(BlacklistCheckingJwtDecoder.class);
                });
    }

    @Test
    @DisplayName("Spring Boot 按 JWKS URI 创建的解码器也必须执行撤销检查")
    void shouldDecorateBootJwksDecoderWithRevocationChecks() {
        contextRunner.withConfiguration(AutoConfigurations.of(OAuth2ResourceServerAutoConfiguration.class))
                .withPropertyValues("spring.security.oauth2.resourceserver.jwt.jwk-set-uri=https://auth.example/jwks",
                        "spring.security.oauth2.resourceserver.jwt.issuer-uri=https://issuer.example")
                .run(context -> assertThat(context.getBean(JwtDecoder.class))
                        .isInstanceOf(RevocationAwareJwtDecoder.class));
    }

    @Test
    @DisplayName("注册 RoleHierarchy 与 eagleAuthz 表达式 Bean，并按多租户开关判定平台管理员")
    void shouldRegisterRoleHierarchyAndPlatformAuthzBean() {
        contextRunner.run(context -> {
            assertThat(context).hasSingleBean(RoleHierarchy.class);
            assertThat(context).hasBean("eagleAuthz");

            RoleHierarchy hierarchy = context.getBean(RoleHierarchy.class);
            var reachable = hierarchy.getReachableGrantedAuthorities(
                    AuthorityUtils.createAuthorityList("ROLE_super_admin"));
            assertThat(reachable)
                    .extracting(GrantedAuthority::getAuthority)
                    .containsExactlyInAnyOrder("ROLE_super_admin", "ROLE_admin", "ROLE_user");

            EagleAuthorizationExpressions authz = context.getBean("eagleAuthz", EagleAuthorizationExpressions.class);

            TenantProperties disabledProps = new TenantProperties();
            disabledProps.setEnabled(false);
            TenantRuntime.configureForTest(disabledProps);

            SecurityContextHolder.getContext().setAuthentication(
                    new TestingAuthenticationToken("admin", null, "ROLE_admin"));
            assertThat(authz.isPlatformAdmin()).isTrue();

            SecurityContextHolder.getContext().setAuthentication(
                    new TestingAuthenticationToken("root", null, "ROLE_super_admin"));
            assertThat(authz.isPlatformAdmin()).isTrue();

            TenantProperties enabledProps = new TenantProperties();
            enabledProps.setEnabled(true);
            TenantRuntime.configureForTest(enabledProps);

            SecurityContextHolder.getContext().setAuthentication(
                    new TestingAuthenticationToken("admin", null, "ROLE_admin"));
            assertThat(authz.isPlatformAdmin()).isFalse();

            SecurityContextHolder.getContext().setAuthentication(
                    new TestingAuthenticationToken("root", null, "ROLE_super_admin"));
            assertThat(authz.isPlatformAdmin()).isTrue();
        });
    }
}
