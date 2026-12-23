package com.eagle.auth.core.infrastructure.config;

import com.eagle.auth.core.domain.port.OnlineUserPort;
import com.eagle.auth.core.infrastructure.adapter.RevocationAudit;
import com.eagle.common.constant.SecurityConstants;
import com.eagle.common.dto.ErrorResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.slf4j.MDC;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;

/** 将 SAS 授权记录与当前 JWT 的会话标识关联，统一主动撤销和管理端强退。 */
@Slf4j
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
            Object actorId = claims.get(SecurityConstants.DETAILS_USER_ID);
            String requestId = MDC.get(ErrorResult.MDC_REQUEST_ID);
            RevocationAudit.bind(jdbc, "USER_LOGOUT", actorId, requestId);
            sessions.forceLogoutByUser(jti, actorId, requestId);
            delegate.remove(authorization);
            return;
        }
        String previousJti = refresh != null ? findPreviousAccessJti(authorization.getId()) : null;
        delegate.save(authorization);
        if (refresh != null) {
            jdbc.update("UPDATE oauth2_authorization SET eagle_access_jti = ? WHERE id = ?", jti, authorization.getId());
            if (previousJti != null && !previousJti.isBlank() && !previousJti.equals(jti)) {
                revokeSupersededAccessToken(previousJti);
            }
        }
    }

    private @Nullable String findPreviousAccessJti(String authorizationId) {
        List<String> existing = jdbc.query(
                "SELECT eagle_access_jti FROM oauth2_authorization WHERE id = ?",
                (rs, rowNum) -> rs.getString(1),
                authorizationId);
        return existing.isEmpty() ? null : existing.getFirst();
    }

    private void revokeSupersededAccessToken(String previousJti) {
        Runnable revoke = () -> {
            try {
                // 授权行的 eagle_access_jti 已被更新为新令牌，此处仅拉黑旧访问令牌并清理在线索引，不影响新刷新令牌。
                sessions.forceLogout(previousJti);
            } catch (RuntimeException ex) {
                log.warn("刷新令牌后撤销旧访问令牌失败，旧令牌将在过期前失效, jti={}", previousJti, ex);
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    revoke.run();
                }
            });
        } else {
            revoke.run();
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
