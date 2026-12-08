package com.eagle.auth.core.application.command;

import org.jspecify.annotations.Nullable;

import java.util.Set;

/**
 * 更新 OAuth2 客户端命令（字段为 {@code null} 表示不修改）。
 */
public record UpdateOAuthClientCommand(
        @Nullable String clientName,
        @Nullable String clientSecret,
        @Nullable Set<String> clientAuthenticationMethods,
        @Nullable Set<String> authorizationGrantTypes,
        @Nullable Set<String> redirectUris,
        @Nullable Set<String> scopes,
        @Nullable Boolean requireProofKey,
        @Nullable Boolean requireAuthorizationConsent,
        @Nullable Long accessTokenTtlSeconds,
        @Nullable Long refreshTokenTtlSeconds
) {
}
