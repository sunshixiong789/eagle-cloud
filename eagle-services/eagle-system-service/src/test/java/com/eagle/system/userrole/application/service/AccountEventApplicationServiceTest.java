package com.eagle.system.userrole.application.service;

import com.eagle.common.exception.DomainException;
import com.eagle.system.tenant.command.TenantMembershipCommand;
import com.eagle.system.userrole.application.event.AccountDeletedMessage;
import com.eagle.system.userrole.application.event.AccountRegisteredMessage;
import com.eagle.system.userrole.config.AdminProperties;
import com.eagle.system.userrole.domain.model.Role;
import com.eagle.system.userrole.domain.model.User;
import com.eagle.system.userrole.domain.port.AccountLifecyclePort;
import com.eagle.system.userrole.domain.repository.RoleRepository;
import com.eagle.system.userrole.domain.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;

import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("AccountEventApplicationService")
class AccountEventApplicationServiceTest {

    @Mock
    private UserRepository userRepository;
    @Mock
    private AccountLifecyclePort accountLifecycle;
    @Mock
    private RoleRepository roleRepository;
    @Mock
    private AdminProperties adminProperties;
    @Mock
    private TenantMembershipCommand tenantMembershipCommand;
    private AccountEventApplicationService service;

    @Test
    @DisplayName("仅姓名也会创建资料，重复和晚到建档不得覆盖后续修改")
    void shouldPreserveEditedProfileWhenRegistrationArrivesLate() {
        var event = new AccountRegisteredMessage();
        event.setAccountId(100L);
        event.setUsername("alice");
        event.setName("建档姓名");
        when(userRepository.existsByAccountId(100L)).thenReturn(false, true, true);
        service.onAccountRegistered(event);
        var saved = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(saved.capture());
        var user = saved.getValue();
        assertThat(user.getProfile().getName()).isEqualTo("建档姓名");
        user.updateProfile(user.getProfile().update("手工修改", "新昵称", null));
        service.onAccountRegistered(event);
        event.setName(null);
        service.onAccountRegistered(event);
        verify(userRepository).save(any(User.class));
        assertThat(user.getProfile().getName()).isEqualTo("手工修改");
        assertThat(user.getProfile().getNickname()).isEqualTo("新昵称");
    }

    @BeforeEach
    void setUp() {
        service = new AccountEventApplicationService(
                userRepository, accountLifecycle, roleRepository, adminProperties,
                tenantMembershipCommand, Optional.empty());
    }

    @Test
    @DisplayName("注册消息缺少账号或用户名时拒绝消费，纠正后可重投且重复投递只创建一次")
    void shouldRejectIncompleteRegistrationAndAllowCorrectedReplayWhenFieldsAreMissing() {
        var event = new AccountRegisteredMessage();
        event.setUsername("alice");
        assertThatThrownBy(() -> service.onAccountRegistered(event)).isInstanceOf(DomainException.class);
        event.setAccountId(100L);
        event.setUsername(null);
        assertThatThrownBy(() -> service.onAccountRegistered(event)).isInstanceOf(DomainException.class);
        event.setUsername("  ");
        assertThatThrownBy(() -> service.onAccountRegistered(event)).isInstanceOf(DomainException.class);
        Mockito.verifyNoInteractions(accountLifecycle, userRepository, tenantMembershipCommand, roleRepository);
        event.setUsername("alice");
        when(userRepository.existsByAccountId(100L)).thenReturn(false, true);
        service.onAccountRegistered(event);
        service.onAccountRegistered(event);
        verify(userRepository).save(any(User.class));
        verify(tenantMembershipCommand).syncDefaultTenantMembership(100L, Set.of(), false);
    }

    @Test
    @DisplayName("注销消息缺少账号时拒绝消费，纠正后才标记终态并清理成员")
    void shouldRejectDeletionWhenAccountIdMissing() {
        var event = new AccountDeletedMessage();
        assertThatThrownBy(() -> service.onAccountDeleted(event)).isInstanceOf(DomainException.class);
        Mockito.verifyNoInteractions(accountLifecycle, userRepository, tenantMembershipCommand);
        event.setAccountId(100L);
        service.onAccountDeleted(event);
        verify(accountLifecycle).lockAndMarkDeleted(100L);
        verify(tenantMembershipCommand).removeAllMembershipsForAccount(100L);
    }

    @Nested
    @DisplayName("onAccountRegistered")
    class OnRegistered {

        @Test
        @DisplayName("首次事件应创建 User 并在默认租户成员中仅分配 user 角色")
        void createsUserOnFirstSeen() {
            AccountRegisteredMessage event = new AccountRegisteredMessage();
            event.setAccountId(100L);
            event.setUsername("alice");
            event.setPhone("13900000000");

            when(userRepository.existsByAccountId(100L)).thenReturn(false);
            Role userRole = Mockito.mock(Role.class);
            when(userRole.getId()).thenReturn(7L);
            when(roleRepository.findByRoleCode("user")).thenReturn(Optional.of(userRole));
            when(adminProperties.getUsername()).thenReturn("admin");

            service.onAccountRegistered(event);

            ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
            verify(userRepository).save(captor.capture());
            assertThat(captor.getValue().getRoleIds()).isEmpty();
            verify(tenantMembershipCommand).syncDefaultTenantMembership(100L, Set.of(7L), false);
            verify(roleRepository, never()).findByRoleCode("admin");
        }

        @Test
        @DisplayName("username 匹配 eagle.admin.username 时在默认租户成员中分配 user + admin + super_admin")
        void assignsAdminRoleWhenUsernameMatches() {
            AccountRegisteredMessage event = new AccountRegisteredMessage();
            event.setAccountId(1L);
            event.setUsername("admin");

            when(userRepository.existsByAccountId(1L)).thenReturn(false);
            Role userRole = Mockito.mock(Role.class);
            when(userRole.getId()).thenReturn(7L);
            Role adminRole = Mockito.mock(Role.class);
            when(adminRole.getId()).thenReturn(1L);
            when(roleRepository.findByRoleCode("user")).thenReturn(Optional.of(userRole));
            when(roleRepository.findByRoleCode("admin")).thenReturn(Optional.of(adminRole));
            when(adminProperties.getUsername()).thenReturn("admin");

            service.onAccountRegistered(event);

            verify(userRepository).save(any(User.class));
            verify(tenantMembershipCommand).syncDefaultTenantMembership(1L, Set.of(7L, 1L), true);
        }

        @Test
        @DisplayName("同一账号注册事件重投递只创建一次用户")
        void shouldCreateUserOnceWhenRegistrationIsRedelivered() {
            AccountRegisteredMessage event = new AccountRegisteredMessage();
            event.setAccountId(100L);
            event.setUsername("alice");
            when(userRepository.existsByAccountId(100L)).thenReturn(false, true);
            when(roleRepository.findByRoleCode("user")).thenReturn(Optional.empty());
            when(adminProperties.getUsername()).thenReturn("admin");

            service.onAccountRegistered(event);
            service.onAccountRegistered(event);

            verify(userRepository).save(any(User.class));
            verify(roleRepository).findByRoleCode("user");
            verify(tenantMembershipCommand).syncDefaultTenantMembership(100L, Set.of(), false);
        }

        @Test
        @DisplayName("已标记删除的账号忽略迟到的注册事件")
        void skipsRegistrationForDeletedAccount() {
            AccountRegisteredMessage event = new AccountRegisteredMessage();
            event.setAccountId(100L);
            event.setUsername("alice");
            when(accountLifecycle.lockAndCheckDeleted(100L)).thenReturn(true);

            service.onAccountRegistered(event);

            Mockito.verifyNoInteractions(userRepository, tenantMembershipCommand);
        }

        @Test
        @DisplayName("用户写入失败应交给消费端重试")
        void propagatesUserInsertFailure() {
            AccountRegisteredMessage event = new AccountRegisteredMessage();
            event.setAccountId(100L);
            event.setUsername("alice");

            when(userRepository.existsByAccountId(100L)).thenReturn(false);
            when(userRepository.save(any(User.class)))
                    .thenThrow(new DataIntegrityViolationException("uk_account_id violation"));

            assertThatThrownBy(() -> service.onAccountRegistered(event))
                    .isInstanceOf(DataIntegrityViolationException.class);
            Mockito.verifyNoInteractions(tenantMembershipCommand);
        }
    }

    @Nested
    @DisplayName("onAccountDeleted")
    class OnDeleted {

        @Test
        @DisplayName("找到 User 时清理租户成员并删除记录")
        void deletesAndEvicts() {
            AccountDeletedMessage event = new AccountDeletedMessage();
            event.setAccountId(200L);
            User user = User.createForAccount(200L, "bob", "13800000000", null);
            when(userRepository.findByAccountId(200L)).thenReturn(Optional.of(user));

            service.onAccountDeleted(event);

            verify(tenantMembershipCommand).removeAllMembershipsForAccount(200L);
            verify(userRepository).delete(user);
        }

        @Test
        @DisplayName("找不到 User 时仍写入删除标记并清理成员关系")
        void recordsDeletionWhenUserAbsent() {
            AccountDeletedMessage event = new AccountDeletedMessage();
            event.setAccountId(200L);
            when(userRepository.findByAccountId(200L)).thenReturn(Optional.empty());

            service.onAccountDeleted(event);

            verify(accountLifecycle).lockAndMarkDeleted(200L);
            verify(tenantMembershipCommand).removeAllMembershipsForAccount(200L);
            verify(userRepository, never()).delete(any(User.class));
        }
    }
}
