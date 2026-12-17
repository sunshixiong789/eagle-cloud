package com.eagle.auth.core.infrastructure.adapter;

import com.eagle.auth.core.application.support.BlacklistChecker;
import com.eagle.auth.core.config.AdminProperties;
import com.eagle.auth.core.domain.AuthErrorCode;
import com.eagle.auth.core.domain.model.Account;
import com.eagle.auth.core.domain.model.enums.AccountStatus;
import com.eagle.auth.core.domain.port.AuthorizationInfo;
import com.eagle.auth.core.domain.port.AuthorizationPort;
import com.eagle.auth.core.domain.repository.AccountRepository;
import com.eagle.common.constant.SecurityConstants;
import com.eagle.common.dto.EagleUser;
import com.eagle.common.tenant.TenantRuntime;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Spring Security UserDetailsService 实现。
 *
 * <p>从 {@link AccountRepository} 取认证凭据，从 {@link AuthorizationPort} 按可选目标租户取授权信息与租户上下文。
 *
 * @author sunshixiong
 */
@Component
@RequiredArgsConstructor
public class EagleUserDetailsServiceImpl implements UserDetailsService {

    private final AccountRepository accountRepository;
    private final Optional<AuthorizationPort> authorizationPort;
    private final BlacklistChecker blacklistChecker;
    private final AdminProperties adminProperties;

    @Override
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public UserDetails loadUserByUsername(String username)
            throws UsernameNotFoundException {
        return loadUserByUsernameAndTenant(username, null);
    }

    /**
     * 按用户名及可选目标租户编码加载用户认证与租户内授权信息。
     *
     * @param username 登录用户名
     * @param tenantId 可选目标租户编码（{@code null} 表示按默认/最近策略自动选租户）
     * @return 完整认证用户实体
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public EagleUser loadUserByUsernameAndTenant(String username, @Nullable String tenantId) {
        Account account = accountRepository.findByUsername(username)
                .orElseThrow(AuthErrorCode.ACCOUNT_NOT_FOUND::toNotFoundException);

        blacklistChecker.checkAccount(account.getId());

        AuthorizationInfo authInfo = loadAuthorization(account, tenantId);

        return new EagleUser(
                account.getId(),
                account.getUsername(),
                account.getPassword(),
                authInfo.name() != null ? authInfo.name() : account.getUsername(),
                account.getPhone(),
                authInfo.avatar(),
                account.getStatus() == AccountStatus.ACTIVE,
                true,
                true,
                account.getStatus() == AccountStatus.ACTIVE,
                authInfo.roleCodes().stream()
                        .<GrantedAuthority>map(code ->
                                new SimpleGrantedAuthority(SecurityConstants.ROLE_START + code))
                        .collect(Collectors.toList()),
                authInfo.tenantId()
        );
    }

    private AuthorizationInfo loadAuthorization(Account account, @Nullable String tenantId) {
        if (authorizationPort.isPresent()) {
            Optional<AuthorizationInfo> result = tenantId == null
                    ? authorizationPort.get().findAuthorizationInfo(account.getId())
                    : authorizationPort.get().findAuthorizationInfo(account.getId(), tenantId);
            return result.orElseGet(AuthorizationInfo::empty);
        }
        if (account.isBootstrapAdmin() && account.getUsername().equals(adminProperties.getUsername())) {
            String fallbackTenantId = TenantRuntime.isEnabled() ? TenantRuntime.getDefaultTenantId() : null;
            Set<String> fallbackRoles = TenantRuntime.isEnabled()
                    ? Set.of("super_admin", "admin")
                    : Set.of("admin");
            return new AuthorizationInfo(adminProperties.getName(), null, fallbackRoles, fallbackTenantId);
        }
        return AuthorizationInfo.empty();
    }
}
