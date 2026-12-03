package com.eagle.auth.core.infrastructure.security;

import com.eagle.auth.core.domain.AuthErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import org.jspecify.annotations.Nullable;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames;
import org.springframework.security.web.authentication.AuthenticationConverter;

import java.util.HashMap;
import java.util.Map;

/** Apple App 登录请求转换器。 */
public class AppleAppAuthenticationConverter implements AuthenticationConverter {

    @Override
    public @Nullable Authentication convert(HttpServletRequest request) {
        String grantType = request.getParameter(OAuth2ParameterNames.GRANT_TYPE);
        if (!AppleAppAuthenticationToken.APPLE_APP.getValue().equals(grantType)) {
            return null;
        }

        String identityToken = request.getParameter("identity_token");
        if (identityToken == null || identityToken.isBlank()) {
            throw AuthErrorCode.APPLE_IDENTITY_TOKEN_REQUIRED.toDomainException();
        }
        String authorizationCode = request.getParameter("authorization_code");
        if (authorizationCode == null || authorizationCode.isBlank()) {
            throw AuthErrorCode.APPLE_AUTHORIZATION_CODE_REQUIRED.toDomainException();
        }
        String nonce = request.getParameter("nonce");
        if (nonce == null || nonce.isBlank()) {
            throw AuthErrorCode.APPLE_NONCE_REQUIRED.toDomainException();
        }
        String fullName = normalizeFullName(request.getParameter("full_name"));
        Authentication clientPrincipal = SecurityContextHolder.getContext().getAuthentication();
        if (clientPrincipal == null) {
            throw new OAuth2AuthenticationException(OAuth2ErrorCodes.INVALID_CLIENT);
        }

        Map<String, Object> additionalParameters = new HashMap<>();
        return new AppleAppAuthenticationToken(
                identityToken, authorizationCode, nonce, fullName,
                clientPrincipal, additionalParameters);
    }

    private @Nullable String normalizeFullName(@Nullable String fullName) {
        if (fullName == null || fullName.isBlank()) {
            return null;
        }
        String normalized = fullName.trim();
        return normalized.length() <= 64 ? normalized : normalized.substring(0, 64);
    }
}
