package com.eagle.monolith.bridge;

import com.eagle.auth.core.domain.port.AuthorizationInfo;
import com.eagle.auth.core.domain.port.AuthorizationPort;
import com.eagle.system.userrole.application.dto.AuthorizationResult;
import com.eagle.system.userrole.application.service.AuthorizationQueryApplicationService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.Set;

/**
 * {@link AuthorizationPort} 的单体进程内直调适配器。
 *
 * <p>直接委托 {@link AuthorizationQueryApplicationService} 查询用户姓名、头像与角色码，
 * 免除跨服务 HTTP 调用与 Consul 服务发现依赖。
 */
@Component
@RequiredArgsConstructor
public class LocalAuthorizationAdapter implements AuthorizationPort {

    private final AuthorizationQueryApplicationService authorizationQueryService;

    @Override
    public Optional<AuthorizationInfo> findAuthorizationInfo(Long accountId) {
        return authorizationQueryService.findByAccountId(accountId)
                .map(LocalAuthorizationAdapter::toAuthorizationInfo);
    }

    private static AuthorizationInfo toAuthorizationInfo(AuthorizationResult result) {
        Set<String> roleCodes = result.roleCodes() != null ? result.roleCodes() : Set.of();
        return new AuthorizationInfo(result.name(), result.avatar(), roleCodes);
    }
}
