package com.eagle.auth.core.infrastructure.config;

import com.eagle.auth.core.domain.port.OnlineUserPort;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;
import org.springframework.transaction.annotation.Transactional;

/** 将 SAS 授权记录与当前 JWT 的会话标识关联，统一主动撤销和管理端强退。 */
@RequiredArgsConstructor
public class RevocableAuthorizationService implements OAuth2AuthorizationService {

    private final OAuth2AuthorizationService delegate;
    private final JdbcOperations jdbc;
    private final OnlineUserPort sessions;

    @Override
    @Transactional
    public void save(OAuth2Authorization authorization) {
        var access = authorization.getAccessToken();
        var refresh = authorization.getRefreshToken();
        var claims = access == null ? null : access.getClaims();
        if (access == null || claims == null || !(claims.get(JwtClaimNames.JTI) instanceof String jti)) {
            delegate.save(authorization);
            return;
        }
        if (access.isInvalidated() || (refresh != null && refresh.isInvalidated())) {
            com.eagle.auth.core.infrastructure.adapter.RevocationAudit.bind(jdbc, "USER_LOGOUT",
                    claims.get(com.eagle.common.constant.SecurityConstants.DETAILS_USER_ID),
                    org.slf4j.MDC.get(com.eagle.common.dto.ErrorResult.MDC_REQUEST_ID));
            sessions.forceLogout(jti);
            delegate.remove(authorization);
            return;
        }
        delegate.save(authorization);
        if (refresh != null) {
            jdbc.update("UPDATE oauth2_authorization SET eagle_access_jti = ? WHERE id = ?", jti, authorization.getId());
        }
    }

    @Override
    public void remove(OAuth2Authorization authorization) {
        delegate.remove(authorization);
    }

    @Override
    public @Nullable OAuth2Authorization findById(String id) {
        return delegate.findById(id);
    }

    @Override
    public @Nullable OAuth2Authorization findByToken(String token, @Nullable OAuth2TokenType tokenType) {
        return delegate.findByToken(token, tokenType);
    }
}
