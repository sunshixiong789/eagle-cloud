package com.eagle.system.userrole.infrastructure.adapter;

import com.eagle.common.constant.SecurityConstants;
import com.eagle.common.exception.ForbiddenException;
import com.eagle.common.exception.NotFoundException;
import com.eagle.resource.server.config.EagleAuthentication;
import com.eagle.resource.server.config.EagleJwtAuthenticationConverter;
import com.eagle.system.userrole.application.service.AuthorizationQueryApplicationService;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Primary;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.stereotype.Component;

import java.util.List;

/** 在 System 和单体的用户认证入口复核签发时的授权，不向旧令牌追加新权限。 */
@Component
@Primary
@RequiredArgsConstructor
public class SystemJwtAuthenticationConverter extends EagleJwtAuthenticationConverter {

    private final AuthorizationQueryApplicationService authorization;

    @Override
    public EagleAuthentication convert(Jwt jwt) {
        var authentication = (EagleAuthentication) super.convert(jwt);
        var user = authentication.getPrincipal();
        String tenantId = user.getTenantId();
        List<String> roles = jwt.getClaimAsStringList(SecurityConstants.DETAILS_ROLES);
        if (roles == null) {
            roles = List.of();
        }
        if (tenantId == null && roles.isEmpty()) {
            // 未分配租户和角色的账号仍可使用原有的登录后自助入口。
            return authentication;
        }
        Long accountId = user.getId();
        try {
            if (accountId != null && authorization.isGrantCurrent(accountId, tenantId, roles)) {
                return authentication;
            }
        } catch (ForbiddenException | NotFoundException ex) {
            throw new InvalidBearerTokenException("Authorization is no longer valid", ex);
        }
        throw new InvalidBearerTokenException("Authorization is no longer valid");
    }
}
