package com.eagle.auth.core.interfaces.controller;

import com.eagle.auth.core.application.service.AccountApplicationService;
import com.eagle.auth.core.application.service.AccountDeletionApplicationService;
import com.eagle.auth.core.application.service.BlacklistApplicationService;
import com.eagle.auth.core.application.service.OAuthClientApplicationService;
import com.eagle.auth.core.domain.model.enums.FreezeReason;
import com.eagle.auth.core.infrastructure.config.AuthWebSecurityConfig;
import com.eagle.auth.core.infrastructure.config.RememberMeProperties;
import com.eagle.auth.core.infrastructure.security.BlacklistAwareJwtDecoder;
import com.eagle.auth.core.infrastructure.security.LoginRateLimitFilter;
import com.eagle.auth.core.interfaces.dto.request.CreateAccountRequest;
import com.eagle.auth.core.interfaces.dto.request.FreezeAccountRequest;
import com.eagle.common.constant.SecurityConstants;
import com.eagle.common.dto.EagleUser;
import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.common.tenant.TenantProperties;
import com.eagle.common.tenant.TenantRuntime;
import com.eagle.resource.server.config.EagleAuthorizationExpressions;
import com.eagle.resource.server.config.ResourceServerAutoConfiguration;
import com.eagle.resource.server.config.TenantContextFilter;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.hierarchicalroles.RoleHierarchy;
import org.springframework.security.access.hierarchicalroles.RoleHierarchyImpl;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.concurrent.atomic.AtomicReference;

@DisplayName("eagle-auth-service 平台级管理员权限双模式收敛测试")
class PlatformAdminSecurityTest {

    @AfterEach
    void cleanup() {
        SecurityContextHolder.clearContext();
        TenantContextHolder.clear();
        TenantRuntime.reset();
    }

    private static void enableMultiTenancy() {
        TenantProperties props = new TenantProperties();
        props.setEnabled(true);
        TenantRuntime.configureForTest(props);
    }

    @Nested
    @SpringJUnitConfig(ControllerMethodSecurity.MethodConfig.class)
    @DisplayName("平台管理控制器方法级安全")
    class ControllerMethodSecurity {

        @TestConfiguration(proxyBeanMethods = false)
        @EnableMethodSecurity
        @Import({OAuthClientController.class, BlacklistController.class, AccountController.class})
        static class MethodConfig {

            @Bean("eagleAuthz")
            EagleAuthorizationExpressions eagleAuthz() {
                return new EagleAuthorizationExpressions();
            }

            @Bean
            RoleHierarchy roleHierarchy() {
                return RoleHierarchyImpl.fromHierarchy("ROLE_super_admin > ROLE_admin\nROLE_admin > ROLE_user");
            }
        }

        @Autowired
        private OAuthClientController oauthClientController;
        @Autowired
        private BlacklistController blacklistController;
        @Autowired
        private AccountController accountController;

        @MockitoBean
        private OAuthClientApplicationService oAuthClientApplicationService;
        @MockitoBean
        private BlacklistApplicationService blacklistApplicationService;
        @MockitoBean
        private AccountApplicationService accountApplicationService;
        @MockitoBean
        private AccountDeletionApplicationService accountDeletionApplicationService;

        private static EagleUser authenticateAs(Long id, String role) {
            EagleUser user = new EagleUser(id, "tester", "", "Tester", null, null,
                    List.of(new SimpleGrantedAuthority(role)));
            SecurityContextHolder.getContext().setAuthentication(
                    new TestingAuthenticationToken(user, null, role));
            return user;
        }

        @Test
        @DisplayName("enabled=false 时 ROLE_admin 与 ROLE_super_admin 均可操作 OAuth 客户端、黑名单与冻结/注销账号")
        void shouldAllowAdminWhenDisabled() {
            when(oAuthClientApplicationService.queryClients(any())).thenReturn(Page.empty());
            when(blacklistApplicationService.queryBlacklist(any(), any())).thenReturn(Page.empty());
            when(accountApplicationService.createAccount(any(), any(), any(), any(), any(), any())).thenReturn(100L);
            var createReq = new CreateAccountRequest("newuser", "Passw0rd!", null, null, null, null);

            authenticateAs(99L, "ROLE_user");
            assertThatThrownBy(() -> accountController.createAccount(createReq))
                    .isInstanceOf(AccessDeniedException.class);

            for (String role : List.of("ROLE_admin", "ROLE_super_admin")) {
                EagleUser principal = authenticateAs(1L, role);
                assertThatCode(() -> accountController.createAccount(createReq))
                        .doesNotThrowAnyException();
                assertThatCode(() -> oauthClientController.queryClients(Pageable.unpaged()))
                        .doesNotThrowAnyException();
                assertThatCode(() -> blacklistController.query(null, null, Pageable.unpaged()))
                        .doesNotThrowAnyException();
                assertThatCode(() -> accountController.freezeAccount(
                        42L, new FreezeAccountRequest(FreezeReason.ADMIN, null, "test"), principal))
                        .doesNotThrowAnyException();
                assertThatCode(() -> accountController.unfreezeAccount(42L, principal))
                        .doesNotThrowAnyException();
                assertThatCode(() -> accountController.deleteAccount(42L))
                        .doesNotThrowAnyException();
            }
        }

        @Test
        @DisplayName("enabled=true 时拦截租户 ROLE_admin（保留本人注销），放行 ROLE_super_admin")
        void shouldRestrictToSuperAdminWhenEnabled() {
            enableMultiTenancy();
            when(oAuthClientApplicationService.queryClients(any())).thenReturn(Page.empty());
            when(blacklistApplicationService.queryBlacklist(any(), any())).thenReturn(Page.empty());
            when(accountApplicationService.createAccount(any(), any(), any(), any(), any(), any())).thenReturn(100L);
            var createReq = new CreateAccountRequest("newuser", "Passw0rd!", null, null, null, null);

            EagleUser tenantAdmin = authenticateAs(77L, "ROLE_admin");
            assertThatThrownBy(() -> accountController.createAccount(createReq))
                    .isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> oauthClientController.queryClients(Pageable.unpaged()))
                    .isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> blacklistController.query(null, null, Pageable.unpaged()))
                    .isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> accountController.freezeAccount(
                    42L, new FreezeAccountRequest(FreezeReason.ADMIN, null, "test"), tenantAdmin))
                    .isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> accountController.unfreezeAccount(42L, tenantAdmin))
                    .isInstanceOf(AccessDeniedException.class);
            assertThatThrownBy(() -> accountController.deleteAccount(42L))
                    .isInstanceOf(AccessDeniedException.class);
            // 账号本人仍可自助注销
            assertThatCode(() -> accountController.deleteAccount(77L))
                    .doesNotThrowAnyException();

            EagleUser superAdmin = authenticateAs(1L, "ROLE_super_admin");
            assertThatCode(() -> accountController.createAccount(createReq))
                    .doesNotThrowAnyException();
            assertThatCode(() -> oauthClientController.queryClients(Pageable.unpaged()))
                    .doesNotThrowAnyException();
            assertThatCode(() -> blacklistController.query(null, null, Pageable.unpaged()))
                    .doesNotThrowAnyException();
            assertThatCode(() -> accountController.freezeAccount(
                    42L, new FreezeAccountRequest(FreezeReason.ADMIN, null, "test"), superAdmin))
                    .doesNotThrowAnyException();
            assertThatCode(() -> accountController.unfreezeAccount(42L, superAdmin))
                    .doesNotThrowAnyException();
            assertThatCode(() -> accountController.deleteAccount(42L))
                    .doesNotThrowAnyException();
        }
    }

    @Nested
    @DisplayName("AuthWebSecurityConfig 过滤链与 /actuator/** 权限")
    class WebSecurityChain {

        private final BlacklistAwareJwtDecoder decoder = mock(BlacklistAwareJwtDecoder.class);
        private final LoginRateLimitFilter passThroughRateLimitFilter = createPassThroughFilter();
        private final WebApplicationContextRunner runner = new WebApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(ResourceServerAutoConfiguration.class))
                .withUserConfiguration(AuthWebSecurityConfig.class)
                .withBean(BlacklistAwareJwtDecoder.class, () -> decoder)
                .withBean(UserDetailsService.class, () -> mock(UserDetailsService.class))
                .withBean(SecurityContextRepository.class, HttpSessionSecurityContextRepository::new)
                .withBean(LoginRateLimitFilter.class, () -> passThroughRateLimitFilter)
                .withBean(RememberMeProperties.class, () -> {
                    RememberMeProperties props = new RememberMeProperties();
                    props.setKey("test-remember-me-key");
                    return props;
                });

        private static LoginRateLimitFilter createPassThroughFilter() {
            LoginRateLimitFilter filter = mock(LoginRateLimitFilter.class);
            try {
                doAnswer(invocation -> {
                    ServletRequest req = invocation.getArgument(0);
                    ServletResponse res = invocation.getArgument(1);
                    FilterChain chain = invocation.getArgument(2);
                    chain.doFilter(req, res);
                    return null;
                }).when(filter).doFilter(any(), any(), any());
            } catch (Exception ex) {
                throw new IllegalStateException(ex);
            }
            return filter;
        }

        @Test
        @DisplayName("挂载 TenantContextFilter，且 /actuator/** 按多租户开关收紧到 super_admin")
        void shouldMountTenantContextFilterAndProtectActuator() {
            runner.run(context -> {
                assertThat(context.getBeansOfType(SecurityFilterChain.class))
                        .containsOnlyKeys("defaultSecurityFilterChain");
                FilterChainProxy chain = context.getBean(FilterChainProxy.class);
                SecurityFilterChain webChain = chain.getFilterChains().getFirst();
                List<Filter> filters = webChain.getFilters();
                int bearerIdx = -1;
                int tenantIdx = -1;
                for (int i = 0; i < filters.size(); i++) {
                    if (filters.get(i) instanceof BearerTokenAuthenticationFilter) {
                        bearerIdx = i;
                    } else if (filters.get(i) instanceof TenantContextFilter) {
                        tenantIdx = i;
                    }
                }
                assertThat(bearerIdx).isGreaterThanOrEqualTo(0);
                assertThat(tenantIdx).isGreaterThan(bearerIdx);

                when(decoder.decode("admin-jwt")).thenReturn(userJwt("admin", "admin", "0"));
                when(decoder.decode("super-jwt")).thenReturn(userJwt("super", "super_admin", "0"));

                // enabled=false：ROLE_admin 允许访问 /actuator/metrics
                assertThat(callActuator(chain, "admin-jwt", null)).isEqualTo(204);
                assertThat(callActuator(chain, "super-jwt", null)).isEqualTo(204);

                // enabled=true：ROLE_admin 403，ROLE_super_admin 204 且请求内绑定租户上下文，请求结束自动清理
                enableMultiTenancy();
                assertThat(callActuator(chain, "admin-jwt", null)).isEqualTo(403);
                AtomicReference<String> observedTenant = new AtomicReference<>();
                assertThat(callActuator(chain, "super-jwt", observedTenant)).isEqualTo(204);
                assertThat(observedTenant.get()).isEqualTo("0");
                assertThat(TenantContextHolder.getTenantId()).isNull();
            });
        }

        private static Jwt userJwt(String username, String role, String tenantId) {
            return Jwt.withTokenValue(role + "-jwt")
                    .header("alg", "RS256")
                    .subject(username)
                    .expiresAt(Instant.now().plusSeconds(300))
                    .claim(SecurityConstants.DETAILS_USERNAME, username)
                    .claim(SecurityConstants.DETAILS_USER_ID, 1L)
                    .claim(SecurityConstants.DETAILS_ROLES, List.of(role))
                    .claim(SecurityConstants.DETAILS_TENANT_ID, tenantId)
                    .build();
        }

        private static int callActuator(
                FilterChainProxy chain,
                String token,
                AtomicReference<String> observedTenant) throws Exception {
            MockHttpServletRequest request = new MockHttpServletRequest("GET", "/actuator/metrics");
            request.addHeader("Authorization", "Bearer " + token);
            MockHttpServletResponse response = new MockHttpServletResponse();
            chain.doFilter(request, response, (req, res) -> {
                if (observedTenant != null) {
                    observedTenant.set(TenantContextHolder.getTenantId());
                }
                ((HttpServletResponse) res).setStatus(204);
            });
            return response.getStatus();
        }
    }
}
