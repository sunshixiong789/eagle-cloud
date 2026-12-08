package com.eagle.resource.server.config;

import com.eagle.common.constant.SecurityConstants;
import com.eagle.common.dto.EagleUser;
import com.eagle.common.tenant.TenantProperties;
import com.eagle.common.tenant.TenantRuntime;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link EagleJwtAuthenticationConverter} 单元测试。
 */
@DisplayName("EagleJwtAuthenticationConverter")
class EagleJwtAuthenticationConverterTest {

    private final EagleJwtAuthenticationConverter converter = new EagleJwtAuthenticationConverter();

    @AfterEach
    void tearDown() {
        TenantRuntime.reset();
    }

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
                        "scope", "profile"));

        AbstractAuthenticationToken token = converter.convert(jwt);

        assertThat(token.getAuthorities())
                .extracting(GrantedAuthority::getAuthority)
                .containsExactly("SCOPE_profile");
    }

    @Test
    @DisplayName("没有用户名声明时沿用 subject，显式空角色不会产生角色权限")
    void shouldUseSubjectWhenUsernameClaimIsAbsent() {
        Jwt jwt = fixtureJwt()
                .subject("alice")
                .claim(SecurityConstants.DETAILS_ROLES, List.of())
                .build();

        var authentication = (EagleAuthentication) converter.convert(jwt);

        assertThat(authentication.getPrincipal().getUsername()).isEqualTo("alice");
        assertThat(authentication.getAuthorities()).isEmpty();
    }

    @Test
    @DisplayName("没有用户名和 subject 时拒绝构造用户身份")
    void shouldRejectUserAuthenticationWhenUsernameAndSubjectAreAbsent() {
        Jwt jwt = fixtureJwt().claim("scope", "profile").build();

        assertThatThrownBy(() -> converter.convert(jwt))
                .isInstanceOf(InvalidBearerTokenException.class)
                .hasMessageContaining("Missing username");
    }

    @Test
    @DisplayName("用户认证链拒绝已由解码器识别的服务身份")
    void shouldRejectUserAuthenticationWhenTokenIsForServiceUse() {
        Jwt jwt = fixtureJwt()
                .subject("fixture-service")
                .claim(SecurityConstants.TOKEN_USE, SecurityConstants.SERVICE_TOKEN)
                .build();

        assertThatThrownBy(() -> converter.convert(jwt))
                .isInstanceOf(InvalidBearerTokenException.class)
                .hasMessageContaining("user access token");
    }

    @Test
    @DisplayName("多租户开启且 tenant_id 合法时写入 EagleUser.tenantId")
    void shouldPopulateTenantIdWhenMultiTenancyEnabled() {
        TenantProperties props = new TenantProperties();
        props.setEnabled(true);
        TenantRuntime.configureForTest(props);

        Jwt jwt = fixtureJwt()
                .subject("alice")
                .claim(SecurityConstants.DETAILS_TENANT_ID, "t1")
                .build();

        var authentication = (EagleAuthentication) converter.convert(jwt);
        assertThat(authentication.getPrincipal().getTenantId()).isEqualTo("t1");
    }

    @Test
    @DisplayName("多租户开启且 tenant_id 非法时抛出 InvalidBearerTokenException")
    void shouldRejectInvalidTenantIdClaimWhenMultiTenancyEnabled() {
        TenantProperties props = new TenantProperties();
        props.setEnabled(true);
        TenantRuntime.configureForTest(props);

        Jwt jwt = fixtureJwt()
                .subject("alice")
                .claim(SecurityConstants.DETAILS_TENANT_ID, "../bad")
                .build();

        assertThatThrownBy(() -> converter.convert(jwt))
                .isInstanceOf(InvalidBearerTokenException.class)
                .hasMessageContaining("Invalid tenant_id");
    }

    @Test
    @DisplayName("多租户关闭时忽略 JWT 中的 tenant_id claim")
    void shouldIgnoreTenantIdClaimWhenMultiTenancyDisabled() {
        TenantProperties props = new TenantProperties();
        props.setEnabled(false);
        TenantRuntime.configureForTest(props);

        Jwt jwt = fixtureJwt()
                .subject("alice")
                .claim(SecurityConstants.DETAILS_TENANT_ID, "t1")
                .build();

        var authentication = (EagleAuthentication) converter.convert(jwt);
        assertThat(authentication.getPrincipal().getTenantId()).isNull();
    }

    private static Jwt.Builder fixtureJwt() {
        return Jwt.withTokenValue("test-credential").header("alg", "RS256");
    }
}
