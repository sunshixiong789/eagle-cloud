package com.eagle.system.userrole.application.service;

import com.eagle.system.tenant.command.TenantMembershipCommand;
import com.eagle.system.tenant.query.TenantMembershipQuery;
import com.eagle.system.userrole.application.dto.AuthorizationResult;
import com.eagle.system.userrole.domain.model.Role;
import com.eagle.system.userrole.domain.model.User;
import com.eagle.system.userrole.domain.model.enums.Gender;
import com.eagle.system.userrole.domain.model.valueobject.UserProfile;
import com.eagle.system.userrole.domain.repository.RoleRepository;
import com.eagle.system.userrole.domain.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * AuthorizationQueryApplicationService 为 auth-service 提供 /internal/authorization/{accountId} 数据,
 * 单元测试覆盖:找不到用户、权威成员角色分配和启停状态，以及缺失的用户资料。
 */
@ExtendWith(MockitoExtension.class)
class AuthorizationQueryApplicationServiceTest {

    private static final Long ACCOUNT_ID = 100L;

    @Mock
    UserRepository userRepository;
    @Mock
    RoleRepository roleRepository;
    @Mock
    TenantMembershipQuery tenantMembershipQuery;
    @Mock
    TenantMembershipCommand tenantMembershipCommand;
    AuthorizationQueryApplicationService service;

    @BeforeEach
    void setUp() {
        service = new AuthorizationQueryApplicationService(
                userRepository, roleRepository, tenantMembershipQuery, tenantMembershipCommand, Optional.empty());
    }

    private User sampleUser() {
        UserProfile profile = new UserProfile("https://a.png", "Alice", "Alice Real", Gender.FEMALE, "bio");
        return User.create(ACCOUNT_ID, "alice", "alice@example.com", profile);
    }

    @Nested
    @DisplayName("findByAccountId")
    class FindByAccountId {

        @Test
        @DisplayName("用户缺失时应返回空")
        void shouldReturnEmptyWhenUserMissing() {
            when(userRepository.findByAccountId(ACCOUNT_ID)).thenReturn(Optional.empty());
            assertTrue(service.findByAccountId(ACCOUNT_ID).isEmpty());
            verify(roleRepository, never()).findAllById(any());
        }

        @Test
        @DisplayName("无角色时应正常返回用户资料与空角色集合")
        void shouldHandleUserWithoutRoles() {
            when(userRepository.findByAccountId(ACCOUNT_ID)).thenReturn(Optional.of(sampleUser()));
            when(tenantMembershipQuery.findMemberRoleIdsByAccountIds("0", Set.of(ACCOUNT_ID)))
                    .thenReturn(Map.of());

            AuthorizationResult view = service.findByAccountId(ACCOUNT_ID).orElseThrow();

            assertEquals("Alice Real", view.name());
            assertTrue(view.roleCodes().isEmpty());
            verify(roleRepository, never()).findAllById(any());
        }

        @Test
        @DisplayName("应从默认租户权威成员关系映射角色编码")
        void shouldMapRoleCodes() {
            User user = sampleUser();
            when(userRepository.findByAccountId(ACCOUNT_ID)).thenReturn(Optional.of(user));
            when(tenantMembershipQuery.findMemberRoleIdsByAccountIds("0", Set.of(ACCOUNT_ID)))
                    .thenReturn(Map.of(ACCOUNT_ID, Set.of(1L, 2L)));
            Role admin = Role.create("Admin", "admin", null, 1);
            Role operator = Role.create("Operator", "operator", null, 2);
            when(roleRepository.findAllById(Set.of(1L, 2L))).thenReturn(List.of(admin, operator));

            AuthorizationResult view = service.findByAccountId(ACCOUNT_ID).orElseThrow();
            assertEquals(Set.of("admin", "operator"), view.roleCodes());
        }

        @Test
        @DisplayName("已分配的角色停用后，授权查询只返回仍启用的角色")
        void shouldExcludeDisabledRolesWhenQueryingAssignedRoles() {
            User user = sampleUser();
            Role active = Role.create("Operator", "operator", null, 1);
            Role disabled = Role.create("Reviewer", "reviewer", null, 2);
            disabled.disable();
            when(userRepository.findByAccountId(ACCOUNT_ID)).thenReturn(Optional.of(user));
            when(tenantMembershipQuery.findMemberRoleIdsByAccountIds("0", Set.of(ACCOUNT_ID)))
                    .thenReturn(Map.of(ACCOUNT_ID, Set.of(1L, 2L)));
            when(roleRepository.findAllById(Set.of(1L, 2L))).thenReturn(List.of(active, disabled));

            AuthorizationResult view = service.findByAccountId(ACCOUNT_ID).orElseThrow();

            assertEquals(Set.of("operator"), view.roleCodes());
        }

        @Test
        @DisplayName("资料为空时应正常返回 null 姓名与空角色")
        void shouldHandleNullProfile() {
            User user = User.create(ACCOUNT_ID, "alice", "alice@example.com", null);
            when(userRepository.findByAccountId(ACCOUNT_ID)).thenReturn(Optional.of(user));
            when(tenantMembershipQuery.findMemberRoleIdsByAccountIds("0", Set.of(ACCOUNT_ID)))
                    .thenReturn(Map.of());

            AuthorizationResult view = service.findByAccountId(ACCOUNT_ID).orElseThrow();
            assertNull(view.name());
            assertTrue(view.roleCodes().isEmpty());
        }
    }
}
