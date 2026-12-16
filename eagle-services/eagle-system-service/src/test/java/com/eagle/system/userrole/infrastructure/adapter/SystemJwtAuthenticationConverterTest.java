package com.eagle.system.userrole.infrastructure.adapter;

import com.eagle.common.constant.SecurityConstants;
import com.eagle.common.exception.ForbiddenException;
import com.eagle.common.exception.NotFoundException;
import com.eagle.common.tenant.TenantProperties;
import com.eagle.common.tenant.TenantRuntime;
import com.eagle.system.userrole.application.service.AuthorizationQueryApplicationService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SystemJwtAuthenticationConverterTest {

    private final AuthorizationQueryApplicationService authorization = mock(AuthorizationQueryApplicationService.class);
    private final SystemJwtAuthenticationConverter converter = new SystemJwtAuthenticationConverter(authorization);

    @BeforeEach
    void setUp() {
        var properties = new TenantProperties();
        properties.setEnabled(true);
        TenantRuntime.configureForTest(properties);
    }

    @AfterEach
    void tearDown() {
        TenantRuntime.reset();
    }

    @Test
    @DisplayName("原令牌在角色收回后失效，同一账号其他租户的角色与 scope 保持不变")
    void shouldRejectOnlyAffectedTenantWhenRoleRevoked() {
        var alpha = token("alpha", List.of("admin"));
        var beta = token("beta", List.of("user"));
        when(authorization.isGrantCurrent(42L, "alpha", List.of("admin"))).thenReturn(true, false);
        when(authorization.isGrantCurrent(42L, "beta", List.of("user"))).thenReturn(true);

        assertThat(converter.convert(alpha).isAuthenticated()).isTrue();
        assertThatThrownBy(() -> converter.convert(alpha)).isInstanceOf(InvalidBearerTokenException.class);
        assertThat(converter.convert(beta).getAuthorities()).extracting(GrantedAuthority::getAuthority)
                .containsExactlyInAnyOrder("ROLE_user", "SCOPE_read");
    }

    @Test
    @DisplayName("无角色的已绑定令牌也要复核租户状态与成员资格")
    void shouldRejectBoundTokenWhenTenantUnavailable() {
        var jwt = token("alpha", List.of());
        when(authorization.isGrantCurrent(42L, "alpha", List.of()))
                .thenThrow(ForbiddenException.class).thenThrow(NotFoundException.class);

        assertThatThrownBy(() -> converter.convert(jwt)).isInstanceOf(InvalidBearerTokenException.class)
                .hasCauseInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> converter.convert(jwt)).isInstanceOf(InvalidBearerTokenException.class)
                .hasCauseInstanceOf(NotFoundException.class);
    }

    @Test
    @DisplayName("未绑定租户且无角色的登录令牌不会自动选择租户")
    void shouldPreserveUnboundLoginWhenNoRolesAssigned() {
        var jwt = Jwt.withTokenValue("test").header("alg", "RS256").subject("alice")
                .claim(SecurityConstants.DETAILS_USER_ID, 42L).build();
        assertThat(converter.convert(jwt).getAuthorities()).isEmpty();
        verifyNoInteractions(authorization);
    }

    @Test
    @DisplayName("角色令牌缺少账号 ID 时拒绝认证")
    void shouldRejectRoleGrantWhenAccountIdMissing() {
        var jwt = Jwt.withTokenValue("test").header("alg", "RS256").subject("alice")
                .claim(SecurityConstants.DETAILS_ROLES, List.of("admin")).build();
        assertThatThrownBy(() -> converter.convert(jwt)).isInstanceOf(InvalidBearerTokenException.class);
        verifyNoInteractions(authorization);
    }

    private static Jwt token(String tenant, List<String> roles) {
        return Jwt.withTokenValue("test").header("alg", "RS256").subject("alice")
                .claim(SecurityConstants.DETAILS_USER_ID, 42L)
                .claim(SecurityConstants.DETAILS_TENANT_ID, tenant)
                .claim(SecurityConstants.DETAILS_ROLES, roles)
                .claim("scope", "read").build();
    }
}
