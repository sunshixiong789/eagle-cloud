package com.eagle.resource.server.config;

import com.eagle.common.constant.SecurityConstants;
import com.eagle.common.tenant.TenantRuntime;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Objects;

/**
 * 资源服务器 SpEL 授权表达式助手（Bean 名 {@code eagleAuthz}）。
 *
 * <p>供 {@code @PreAuthorize("@eagleAuthz.isPlatformAdmin()")} 等方法级安全表达式使用：
 * <ul>
 *   <li>多租户开启时，仅 {@code ROLE_super_admin} 视为平台管理员</li>
 *   <li>多租户关闭（单租户兼容模式）时，{@code ROLE_super_admin} 与 {@code ROLE_admin} 均视为平台管理员</li>
 * </ul>
 */
public class EagleAuthorizationExpressions {

    private static final String SUPER_ADMIN_ROLE = SecurityConstants.ROLE_START + "super_admin";
    private static final String ADMIN_ROLE = SecurityConstants.ROLE_START + "admin";

    /**
     * 判断当前已认证主体是否为平台管理员。
     *
     * @return 具备平台管理员权限返回 {@code true}
     */
    public boolean isPlatformAdmin() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || auth instanceof AnonymousAuthenticationToken) {
            return false;
        }
        if (TenantRuntime.isEnabled()) {
            return hasAuthority(auth, SUPER_ADMIN_ROLE);
        }
        return hasAuthority(auth, SUPER_ADMIN_ROLE) || hasAuthority(auth, ADMIN_ROLE);
    }

    private static boolean hasAuthority(Authentication auth, String authority) {
        return auth.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .filter(Objects::nonNull)
                .anyMatch(authority::equals);
    }
}
