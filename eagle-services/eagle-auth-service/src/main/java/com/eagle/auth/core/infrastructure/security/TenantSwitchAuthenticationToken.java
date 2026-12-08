package com.eagle.auth.core.infrastructure.security;

import lombok.Getter;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.server.authorization.authentication.OAuth2AuthorizationGrantAuthenticationToken;

import java.io.Serial;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * OAuth2 自定义 {@code tenant_switch} 授权认证令牌。
 */
@Getter
public class TenantSwitchAuthenticationToken extends OAuth2AuthorizationGrantAuthenticationToken {

    /**
     * 租户切换授权类型标识。
     */
    public static final AuthorizationGrantType TENANT_SWITCH =
            new AuthorizationGrantType("tenant_switch");

    @Serial
    private static final long serialVersionUID = 1L;

    private final String subjectToken;
    private final String targetTenantId;
    private final LinkedHashSet<String> scopes;

    public TenantSwitchAuthenticationToken(
            String subjectToken,
            String targetTenantId,
            Set<String> scopes,
            Authentication clientPrincipal,
            Map<String, Object> additionalParameters) {
        super(TENANT_SWITCH, clientPrincipal, additionalParameters);
        this.subjectToken = subjectToken;
        this.targetTenantId = targetTenantId;
        this.scopes = scopes == null ? new LinkedHashSet<>() : new LinkedHashSet<>(scopes);
    }

    /**
     * 返回请求授权范围的不可变视图。
     *
     * @return 请求授权范围集合
     */
    public Set<String> getScopes() {
        return Collections.unmodifiableSet(scopes);
    }
}
