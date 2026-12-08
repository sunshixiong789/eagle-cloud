package com.eagle.auth.core.infrastructure.security;

import com.eagle.auth.core.domain.AuthErrorCode;
import com.eagle.common.exception.AppException;
import com.eagle.common.tenant.TenantIdValidator;
import jakarta.servlet.http.HttpServletRequest;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames;
import org.springframework.security.web.authentication.AuthenticationConverter;
import org.springframework.util.StringUtils;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * {@code grant_type=tenant_switch} 请求转换器。
 *
 * <p>从表单参数或 {@code Authorization: Bearer <token>} 请求头提取原用户令牌（忽略 {@code Basic} 认证头），
 * 并严格校验目标 {@code tenant_id} 格式。
 */
public class TenantSwitchAuthenticationConverter implements AuthenticationConverter {

    private static final String PARAM_SUBJECT_TOKEN = "subject_token";
    private static final String PARAM_TENANT_ID = "tenant_id";
    private static final String BEARER_PREFIX = "Bearer ";

    @Override
    public @Nullable Authentication convert(HttpServletRequest request) {
        String grantType = request.getParameter(OAuth2ParameterNames.GRANT_TYPE);
        if (!TenantSwitchAuthenticationToken.TENANT_SWITCH.getValue().equals(grantType)) {
            return null;
        }

        String targetTenantId = extractAndValidateTenantId(request);
        String subjectToken = extractSubjectToken(request);
        Set<String> scopes = extractScopes(request);

        Authentication clientPrincipal = SecurityContextHolder.getContext().getAuthentication();
        if (clientPrincipal == null) {
            throw new OAuth2AuthenticationException(OAuth2ErrorCodes.INVALID_CLIENT);
        }

        Map<String, Object> additionalParameters = new HashMap<>();
        request.getParameterMap().forEach((key, values) -> {
            if (!OAuth2ParameterNames.GRANT_TYPE.equals(key)
                    && !OAuth2ParameterNames.CLIENT_ID.equals(key)
                    && !OAuth2ParameterNames.SCOPE.equals(key)
                    && values.length > 0) {
                additionalParameters.put(key, values.length == 1 ? values[0] : values);
            }
        });

        return new TenantSwitchAuthenticationToken(
                subjectToken, targetTenantId, scopes, clientPrincipal, additionalParameters);
    }

    private static String extractAndValidateTenantId(HttpServletRequest request) {
        String rawTenantId = request.getParameter(PARAM_TENANT_ID);
        if (!StringUtils.hasText(rawTenantId)) {
            throw new OAuth2AuthenticationException(new OAuth2Error(
                    OAuth2ErrorCodes.INVALID_REQUEST,
                    AuthErrorCode.TENANT_SWITCH_TENANT_ID_REQUIRED.getDefaultMessage(),
                    null));
        }
        try {
            return TenantIdValidator.validate(rawTenantId);
        } catch (AppException ex) {
            throw new OAuth2AuthenticationException(new OAuth2Error(
                    OAuth2ErrorCodes.INVALID_REQUEST,
                    AuthErrorCode.TENANT_SWITCH_TENANT_ID_REQUIRED.getDefaultMessage(),
                    null), ex);
        }
    }

    private static String extractSubjectToken(HttpServletRequest request) {
        String paramToken = request.getParameter(PARAM_SUBJECT_TOKEN);
        if (StringUtils.hasText(paramToken)) {
            return paramToken.trim();
        }
        String authHeader = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (authHeader != null && authHeader.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())) {
            String bearerToken = authHeader.substring(BEARER_PREFIX.length()).trim();
            if (StringUtils.hasText(bearerToken)) {
                return bearerToken;
            }
        }
        throw new OAuth2AuthenticationException(new OAuth2Error(
                OAuth2ErrorCodes.INVALID_REQUEST,
                AuthErrorCode.TENANT_SWITCH_SUBJECT_TOKEN_REQUIRED.getDefaultMessage(),
                null));
    }

    private static Set<String> extractScopes(HttpServletRequest request) {
        String scope = request.getParameter(OAuth2ParameterNames.SCOPE);
        if (!StringUtils.hasText(scope)) {
            return Collections.emptySet();
        }
        Set<String> scopes = new HashSet<>(Arrays.asList(StringUtils.delimitedListToStringArray(scope, " ")));
        return Collections.unmodifiableSet(scopes);
    }
}
