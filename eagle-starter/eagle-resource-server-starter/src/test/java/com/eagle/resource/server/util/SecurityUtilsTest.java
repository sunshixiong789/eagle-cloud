package com.eagle.resource.server.util;

import com.eagle.common.constant.SecurityConstants;
import com.eagle.common.dto.EagleUser;
import com.eagle.resource.server.config.EagleAuthentication;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link SecurityUtils} 单元测试。
 */
@DisplayName("SecurityUtils")
class SecurityUtilsTest {

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("未认证时所有查询方法返回 null / false")
    void shouldReturnNullAndFalseWhenUnauthenticated() {
        assertThat(SecurityUtils.getAuthentication()).isNull();
        assertThat(SecurityUtils.getCurrentUser()).isNull();
        assertThat(SecurityUtils.getCurrentUserId()).isNull();
        assertThat(SecurityUtils.getCurrentUsername()).isNull();
        assertThat(SecurityUtils.hasRole("admin")).isFalse();
        assertThat(SecurityUtils.hasAnyRole("admin", "user")).isFalse();
    }

    @Test
    @DisplayName("认证为 EagleAuthentication 时直接返回 principal 与角色判断")
    void shouldResolveEagleAuthentication() {
        List<SimpleGrantedAuthority> authorities = List.of(new SimpleGrantedAuthority("ROLE_admin"));
        EagleUser user = new EagleUser(7L, "bob", "", "Bob", "13900001111", null, authorities);
        Jwt jwt = Jwt.withTokenValue("t").header("alg", "none").claim("sub", "bob").build();
        SecurityContextHolder.getContext().setAuthentication(new EagleAuthentication(jwt, user, authorities));

        assertThat(SecurityUtils.getCurrentUser()).isSameAs(user);
        assertThat(SecurityUtils.getCurrentUserId()).isEqualTo(7L);
        assertThat(SecurityUtils.getCurrentUsername()).isEqualTo("bob");
        assertThat(SecurityUtils.hasRole("admin")).isTrue();
        assertThat(SecurityUtils.hasRole("guest")).isFalse();
        assertThat(SecurityUtils.hasAnyRole("guest", "admin")).isTrue();
    }

    @Test
    @DisplayName("认证为 JwtAuthenticationToken 时回退从 Claims 解析 EagleUser")
    void shouldFallbackToJwtAuthenticationToken() {
        Jwt jwt = new Jwt(
                "t",
                Instant.now(),
                Instant.now().plusSeconds(60),
                Map.of("alg", "none"),
                Map.of(
                        SecurityConstants.DETAILS_USER_ID, 99L,
                        SecurityConstants.DETAILS_USERNAME, "carol",
                        SecurityConstants.DETAILS_USER_NAME, "Carol",
                        SecurityConstants.DETAILS_ROLES, List.of("user")
                ));
        SecurityContextHolder.getContext().setAuthentication(
                new JwtAuthenticationToken(jwt, List.of(new SimpleGrantedAuthority("ROLE_user"))));

        EagleUser user = SecurityUtils.getCurrentUser();
        assertThat(user).isNotNull();
        assertThat(user.getId()).isEqualTo(99L);
        assertThat(user.getUsername()).isEqualTo("carol");
        assertThat(SecurityUtils.hasRole("user")).isTrue();
    }

    @Test
    @DisplayName("服务令牌不可冒充用户，用户缺角色或用户名时保持最小权限")
    void shouldIgnoreMachineIdentityWhenJwtIncludesUserClaims() {
        var service = Jwt.withTokenValue("machine").header("alg", "RS256")
                .claim(SecurityConstants.TOKEN_USE, SecurityConstants.SERVICE_TOKEN)
                .claim(SecurityConstants.DETAILS_USER_ID, 42L).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(service));
        assertThat(SecurityUtils.getCurrentUser()).isNull();
        for (boolean empty : List.of(true, false)) {
            var user = Jwt.withTokenValue("user").header("alg", "RS256").subject("fallback")
                    .claim(SecurityConstants.DETAILS_USER_ID, 7L);
            if (empty) {
                user.claim(SecurityConstants.DETAILS_ROLES, List.of());
            }
            SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(user.build()));
            assertThat(SecurityUtils.getCurrentUsername()).isEqualTo("fallback");
            assertThat(SecurityUtils.getCurrentUser().getAuthorities()).isEmpty();
        }
    }
}
