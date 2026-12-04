package com.eagle.auth.core.interfaces.dto.response;

import com.eagle.auth.core.domain.model.OAuthClient;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Collections;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * OAuth2 客户端响应
 * <p>
 * 注意：不包含 clientSecret，避免敏感信息泄露
 *
 * @author sunshixiong
 */
public record OAuthClientResponse(
        Long id,
        String clientId,
        String clientName,
        Set<String> clientAuthenticationMethods,
        Set<String> authorizationGrantTypes,
        Set<String> redirectUris,
        Set<String> scopes,
        Boolean requireProofKey,
        Boolean requireAuthorizationConsent,
        Long accessTokenTtlSeconds,
        Long refreshTokenTtlSeconds,
        Instant clientIdIssuedAt,
        Boolean enabled,
        LocalDateTime createTime,
        LocalDateTime updateTime
) {
    /** 从 OAuth2 客户端实体构造响应对象。 */
    public static OAuthClientResponse of(OAuthClient entity) {
        return new OAuthClientResponse(
                entity.getId(),
                entity.getClientId(),
                entity.getClientName(),
                csvToSet(entity.getClientAuthenticationMethods()),
                csvToSet(entity.getAuthorizationGrantTypes()),
                csvToSet(entity.getRedirectUris()),
                csvToSet(entity.getScopes()),
                entity.getRequireProofKey(),
                entity.getRequireAuthorizationConsent(),
                entity.getAccessTokenTtlSeconds(),
                entity.getRefreshTokenTtlSeconds(),
                entity.getClientIdIssuedAt(),
                entity.getEnabled(),
                entity.getCreateTime(),
                entity.getUpdateTime());
    }

    private static Set<String> csvToSet(@Nullable String csv) {
        if (csv == null || csv.isBlank()) {
            return Collections.emptySet();
        }
        return Arrays.stream(csv.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .collect(Collectors.toSet());
    }
}
