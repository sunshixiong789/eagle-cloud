package com.eagle.auth.core.infrastructure.adapter;

import com.eagle.auth.core.config.AdminProperties;
import com.eagle.auth.core.domain.AuthErrorCode;
import com.eagle.auth.core.domain.model.Account;
import com.eagle.auth.core.domain.model.enums.AccountStatus;
import com.eagle.auth.core.domain.model.valueobject.ProfileHints;
import com.eagle.auth.core.domain.port.AuthorizationInfo;
import com.eagle.auth.core.domain.port.AuthorizationPort;
import com.eagle.auth.core.domain.repository.AccountRepository;
import com.eagle.auth.core.infrastructure.security.BlacklistChecker;
import com.eagle.common.dto.EagleUser;
import com.eagle.common.exception.NotFoundException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("登录账号凭据与权限装配")
class EagleUserDetailsServiceImplTest {

    private static final long ACCOUNT_ID = 42L;

    @Mock
    private AccountRepository accountRepository;
    @Mock
    private AuthorizationPort authorizationPort;
    @Mock
    private BlacklistChecker blacklistChecker;

    private final AdminProperties adminProperties = new AdminProperties();

    @Test
    @DisplayName("授权端口有结果时应使用授权资料与角色")
    void shouldUseAuthorizationProfileAndRolesWhenAvailable() {
        givenAccount("alice");
        when(authorizationPort.findAuthorizationInfo(ACCOUNT_ID))
                .thenReturn(Optional.of(new AuthorizationInfo("Alice", "https://example.test/avatar", Set.of("operator"))));

        EagleUser user = loadUser("alice", Optional.of(authorizationPort));

        assertThat(user.getId()).isEqualTo(ACCOUNT_ID);
        assertThat(user.getName()).isEqualTo("Alice");
        assertThat(user.getAvatar()).isEqualTo("https://example.test/avatar");
        assertThat(user.getAuthorities()).extracting(GrantedAuthority::getAuthority).containsExactly("ROLE_operator");
        assertThat(user.isEnabled()).isTrue();
        assertThat(user.isAccountNonLocked()).isTrue();
        verify(blacklistChecker).checkAccount(ACCOUNT_ID);
    }

    @Test
    @DisplayName("冻结账号缺少授权资料时应保留登录名并返回锁定状态")
    void shouldLockFrozenAccountWhenAuthorizationProfileIsMissing() {
        Account account = givenAccount("alice");
        ReflectionTestUtils.setField(account, "status", AccountStatus.FROZEN);
        when(authorizationPort.findAuthorizationInfo(ACCOUNT_ID)).thenReturn(Optional.empty());

        EagleUser user = loadUser("alice", Optional.of(authorizationPort));

        assertThat(user.getName()).isEqualTo("alice");
        assertThat(user.getAuthorities()).isEmpty();
        assertThat(user.isEnabled()).isFalse();
        assertThat(user.isAccountNonLocked()).isFalse();
    }

    @Test
    @DisplayName("缺少授权端口时匹配配置的初始化管理员应保留管理角色")
    void shouldKeepBootstrapAdminRoleWhenAuthorizationPortIsAbsent() {
        givenAccount(adminProperties.getUsername()).markBootstrapAdmin();

        EagleUser user = loadUser(adminProperties.getUsername(), Optional.empty());

        assertThat(user.getName()).isEqualTo(adminProperties.getName());
        assertThat(user.getAuthorities()).extracting(GrantedAuthority::getAuthority).containsExactly("ROLE_admin");
    }

    @Test
    @DisplayName("初始化管理员标记与当前配置不匹配时应返回空权限")
    void shouldReturnNoRolesWhenBootstrapUsernameDoesNotMatch() {
        givenAccount("previous-admin").markBootstrapAdmin();

        assertThat(loadUser("previous-admin", Optional.empty()).getAuthorities()).isEmpty();
    }

    @Test
    @DisplayName("账号不存在时应在检查黑名单和查询权限前返回错误")
    void shouldStopWhenAccountDoesNotExist() {
        assertThatThrownBy(() -> loadUser("missing", Optional.of(authorizationPort)))
                .isInstanceOfSatisfying(NotFoundException.class,
                        exception -> assertThat(exception.getErrorCode()).isEqualTo(AuthErrorCode.ACCOUNT_NOT_FOUND));

        verifyNoInteractions(blacklistChecker, authorizationPort);
    }

    @Test
    @DisplayName("账号被拉黑时应终止加载且不请求授权端口")
    void shouldStopBeforeAuthorizationWhenAccountIsBlacklisted() {
        givenAccount("alice");
        var failure = AuthErrorCode.IDENTITY_BLACKLISTED.toForbiddenException();
        doThrow(failure).when(blacklistChecker).checkAccount(ACCOUNT_ID);

        assertThatThrownBy(() -> loadUser("alice", Optional.of(authorizationPort))).isSameAs(failure);
        verifyNoInteractions(authorizationPort);
    }

    private Account givenAccount(String username) {
        Account account = Account.create(username, "encoded-test-password", "13800138000", ProfileHints.EMPTY);
        ReflectionTestUtils.setField(account, "id", ACCOUNT_ID);
        when(accountRepository.findByUsername(username)).thenReturn(Optional.of(account));
        return account;
    }

    private EagleUser loadUser(String username, Optional<AuthorizationPort> port) {
        var service = new EagleUserDetailsServiceImpl(accountRepository, port, blacklistChecker, adminProperties);
        return (EagleUser) service.loadUserByUsername(username);
    }
}
