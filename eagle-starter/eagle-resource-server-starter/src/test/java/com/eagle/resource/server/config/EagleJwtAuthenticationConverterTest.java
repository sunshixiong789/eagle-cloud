package com.eagle.resource.server.config;

import com.eagle.common.constant.SecurityConstants;
import com.eagle.common.dto.EagleUser;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link EagleJwtAuthenticationConverter} 单元测试。
 */
@DisplayName("EagleJwtAuthenticationConverter")
class EagleJwtAuthenticationConverterTest {

    private final EagleJwtAuthenticationConverter converter = new EagleJwtAuthenticationConverter();

    @Test
    @DisplayName("应从 JWT 提取 EagleUser 字段并合并 ROLE_ 与 SCOPE_ 权限")
    void shouldConvertJwtWithRolesAndScopes() {
        Jwt jwt = new Jwt(
                "token-value",
                Instant.now(),
                Instant.now().plusSeconds(300),
                Map.of("alg", "RS256"),
                Map.of(
                        "sub", "alice",
                        SecurityConstants.DETAILS_USER_ID, 42L,
                        SecurityConstants.DETAILS_USERNAME, "alice",
                        SecurityConstants.DETAILS_USER_NAME, "Alice",
                        SecurityConstants.DETAILS_PHONE, "13800138000",
                        SecurityConstants.DETAILS_AVATAR, "https://img.example.com/a.png",
                        SecurityConstants.DETAILS_ROLES, List.of("admin", "user"),
                        "scope", "read write"
                ));

        AbstractAuthenticationToken token = converter.convert(jwt);

        assertThat(token).isInstanceOf(EagleAuthentication.class);
        EagleUser principal = ((EagleAuthentication) token).getPrincipal();
        assertThat(principal.getId()).isEqualTo(42L);
        assertThat(principal.getUsername()).isEqualTo("alice");
        assertThat(principal.getName()).isEqualTo("Alice");
        assertThat(principal.getPhone()).isEqualTo("13800138000");
        assertThat(principal.getAvatar()).isEqualTo("https://img.example.com/a.png");

        assertThat(token.getAuthorities())
                .extracting(GrantedAuthority::getAuthority)
                .containsExactlyInAnyOrder("ROLE_admin", "ROLE_user", "SCOPE_read", "SCOPE_write");
    }

    @Test
    @DisplayName("JWT 缺少 roles claim 时仅保留 scope 权限")
    void shouldHandleMissingRolesGracefully() {
        Jwt jwt = new Jwt(
                "token-value",
                Instant.now(),
                Instant.now().plusSeconds(300),
                Map.of("alg", "RS256"),
                Map.of(
                        "sub", "svc-client",
                        SecurityConstants.DETAILS_USERNAME, "svc-client",
                        "scope", "internal"));

        AbstractAuthenticationToken token = converter.convert(jwt);

        assertThat(token.getAuthorities())
                .extracting(GrantedAuthority::getAuthority)
                .containsExactly("SCOPE_internal");
    }
}
