package com.eagle.auth.core.interfaces.dto.request;

import com.eagle.auth.core.application.command.UpdateOAuthClientCommand;
import jakarta.validation.constraints.Size;
import org.jspecify.annotations.Nullable;

import java.util.Set;

/**
 * 更新 OAuth2 客户端请求
 * <p>
 * 字段为 null 表示「不修改」，由应用服务按 null 判断是否覆盖。
 *
 * @author sunshixiong
 */
public record UpdateOAuthClientRequest(

        @Size(max = 200)
        @Nullable String clientName,

        @Size(max = 200)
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
    /** 转换为应用层更新命令。 */
    public UpdateOAuthClientCommand toCommand() {
        return new UpdateOAuthClientCommand(
                clientName,
                clientSecret,
                clientAuthenticationMethods,
                authorizationGrantTypes,
                redirectUris,
                scopes,
                requireProofKey,
                requireAuthorizationConsent,
                accessTokenTtlSeconds,
                refreshTokenTtlSeconds
        );
    }
}
