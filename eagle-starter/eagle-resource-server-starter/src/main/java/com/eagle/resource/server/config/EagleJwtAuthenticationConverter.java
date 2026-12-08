package com.eagle.resource.server.config;

import com.eagle.common.constant.SecurityConstants;
import com.eagle.common.dto.EagleUser;
import com.eagle.common.exception.AppException;
import com.eagle.common.tenant.TenantIdValidator;
import com.eagle.common.tenant.TenantRuntime;
import org.jspecify.annotations.Nullable;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;

/**
 * JWT 认证转换器：将 JWT Token 转换为以 {@link EagleUser} 为 Principal 的 {@link EagleAuthentication}。
 *
 * <p>从 JWT Claims 中提取用户信息，构建 {@link EagleUser} 后存入 {@link EagleAuthentication}，
 * 使得 SpEL 权限表达式可直接访问用户字段：
 * <pre>{@code
 * @PreAuthorize("#userId == authentication.principal.id")
 * }</pre>
 *
 * @author eagle
 */
public class EagleJwtAuthenticationConverter implements Converter<Jwt, AbstractAuthenticationToken> {

    private final JwtGrantedAuthoritiesConverter scopesConverter = new JwtGrantedAuthoritiesConverter();

    /**
     * 从 JWT Claims 中提取角色列表，添加 {@code ROLE_} 前缀后转为 {@link GrantedAuthority}。
     */
    static Collection<GrantedAuthority> extractAuthorities(Jwt jwt) {
        List<String> roles = jwt.getClaim(SecurityConstants.DETAILS_ROLES);
        if (roles == null || roles.isEmpty()) {
            return Collections.emptyList();
        }
        return roles.stream()
                .<GrantedAuthority>map(role -> new SimpleGrantedAuthority(SecurityConstants.ROLE_START + role))
                .toList();
    }

    /** 用户资源和 OIDC 登录端点共用同一条身份边界。 */
    public static Jwt requireUserToken(Jwt jwt) {
        if (SecurityConstants.SERVICE_TOKEN.equals(jwt.getClaim(SecurityConstants.TOKEN_USE))) {
            throw new InvalidBearerTokenException("A user access token is required");
        }
        return jwt;
    }

    @Override
    public AbstractAuthenticationToken convert(Jwt jwt) {
        requireUserToken(jwt);
        Collection<GrantedAuthority> authorities = new ArrayList<>(extractAuthorities(jwt));
        authorities.addAll(scopesConverter.convert(jwt));

        Long userId = jwt.getClaim(SecurityConstants.DETAILS_USER_ID);
        String username = jwt.getClaim(SecurityConstants.DETAILS_USERNAME);
        if (username == null) {
            username = jwt.getSubject();
        }
        if (username == null) {
            throw new InvalidBearerTokenException("Missing username claim");
        }
        String name = jwt.getClaim(SecurityConstants.DETAILS_USER_NAME);
        String phone = jwt.getClaim(SecurityConstants.DETAILS_PHONE);
        String avatar = jwt.getClaim(SecurityConstants.DETAILS_AVATAR);
        String tenantId = extractTenantId(jwt);

        EagleUser user = new EagleUser(userId, username, "", name, phone, avatar, authorities, tenantId);
        return new EagleAuthentication(jwt, user, authorities);
    }

    private static @Nullable String extractTenantId(Jwt jwt) {
        if (!TenantRuntime.isEnabled()) {
            return null;
        }
        String rawTenantId = jwt.getClaimAsString(SecurityConstants.DETAILS_TENANT_ID);
        if (rawTenantId == null || rawTenantId.isBlank()) {
            return null;
        }
        try {
            return TenantIdValidator.validate(rawTenantId);
        } catch (AppException ex) {
            throw new InvalidBearerTokenException("Invalid tenant_id claim", ex);
        }
    }
}
