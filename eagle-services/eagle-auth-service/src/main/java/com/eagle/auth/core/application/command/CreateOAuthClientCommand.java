package com.eagle.auth.core.application.command;

import org.jspecify.annotations.Nullable;

import java.util.Set;

/**
 * 创建 OAuth2 客户端命令。
 */
public record CreateOAuthClientCommand(
        String clientId,
        @Nullable String clientSecret,
        String clientName,
        @Nullable Set<String> clientAuthenticationMethods,
        Set<String> authorizationGrantTypes,
        @Nullable Set<String> redirectUris,
        @Nullable Set<String> scopes,
        Boolean requireProofKey,
        Boolean requireAuthorizationConsent,
        Long accessTokenTtlSeconds,
        Long refreshTokenTtlSeconds
) {
}
