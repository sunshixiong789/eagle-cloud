package com.eagle.datajpa.config;

import com.eagle.common.dto.EagleUser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.domain.AuditorAware;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("JPA 审计用户装配")
class SecurityAuditorAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(SecurityAuditorAutoConfiguration.class));

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("auditPrincipals")
    @DisplayName("只从已认证且具有 ID 的 EagleUser 提取操作者")
    void shouldResolveAuditorWhenSecurityContextChanges(String scenario, Authentication authentication, long id) {
        runner.run(context -> {
            assertThat(context).hasSingleBean(AuditorAware.class);
            AuditorAware<?> auditor = context.getBean(AuditorAware.class);
            assertThat(auditor.getCurrentAuditor().orElseThrow()).isEqualTo(0L);

            SecurityContextHolder.getContext().setAuthentication(authentication);
            assertThat(auditor.getCurrentAuditor().orElseThrow()).isEqualTo(id);

            SecurityContextHolder.clearContext();
            assertThat(auditor.getCurrentAuditor().orElseThrow()).isEqualTo(0L);
        });
    }

    @Test
    @DisplayName("缺少 Spring Security 时跳过安全审计装配")
    void shouldSkipSecurityAuditorWhenSecurityIsAbsent() {
        runner.withClassLoader(new FilteredClassLoader("org.springframework.security"))
                .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(AuditorAware.class));
    }

    @Test
    @DisplayName("应用声明自定义审计用户时使用应用提供的实现")
    void shouldUseCustomAuditorWhenApplicationProvidesOne() {
        runner.withUserConfiguration(CustomAuditorConfiguration.class)
                .run(context -> {
                    assertThat(context).hasSingleBean(AuditorAware.class);
                    assertThat(context.getBean(AuditorAware.class).getCurrentAuditor().orElseThrow())
                            .isEqualTo(99L);
                });
    }

    private static Stream<Arguments> auditPrincipals() {
        var eagleUser = new EagleUser(42L, "alice", "", null, null, null, List.of());
        var userWithoutId = new EagleUser(null, "alice", "", null, null, null, List.of());
        return Stream.of(
                Arguments.of("已认证 EagleUser", authenticated(eagleUser), 42L),
                Arguments.of("未认证 EagleUser", UsernamePasswordAuthenticationToken.unauthenticated(eagleUser, ""), 0L),
                Arguments.of("EagleUser 缺少 ID", authenticated(userWithoutId), 0L),
                Arguments.of("非 EagleUser 的主体", authenticated("service"), 0L),
                Arguments.of("没有认证上下文", null, 0L)
        );
    }

    private static Authentication authenticated(Object principal) {
        return UsernamePasswordAuthenticationToken.authenticated(principal, "", List.of());
    }

    @Configuration(proxyBeanMethods = false)
    static class CustomAuditorConfiguration {

        @Bean
        AuditorAware<Long> customAuditor() {
            return () -> Optional.of(99L);
        }
    }
}
