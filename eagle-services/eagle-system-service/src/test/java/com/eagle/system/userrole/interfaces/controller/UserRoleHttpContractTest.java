package com.eagle.system.userrole.interfaces.controller;

import com.eagle.system.userrole.domain.port.RoleWriteGuard;
import com.eagle.system.tenant.command.TenantMembershipCommand;
import com.eagle.system.tenant.query.TenantMembershipQuery;
import com.eagle.system.userrole.application.service.AuthorizationQueryApplicationService;
import com.eagle.system.userrole.application.service.RoleApplicationService;
import com.eagle.system.userrole.application.service.UserApplicationService;
import com.eagle.system.userrole.application.support.UserPageLocalQuery;
import com.eagle.system.userrole.config.AdminProperties;
import com.eagle.system.userrole.domain.model.Role;
import com.eagle.system.userrole.domain.model.User;
import com.eagle.system.userrole.domain.model.valueobject.UserProfile;
import com.eagle.system.userrole.domain.port.AccountQueryPort;
import com.eagle.system.userrole.domain.port.LoginHistoryPort;
import com.eagle.system.userrole.domain.repository.RoleRepository;
import com.eagle.system.userrole.domain.repository.UserRepository;
import com.eagle.system.userrole.domain.port.MemberUserReads;
import com.eagle.system.userrole.interfaces.controller.internal.AuthorizationInternalController;
import com.eagle.system.userrole.interfaces.dto.request.AssignRolesRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringJUnitConfig(UserRoleHttpContractTest.Config.class)
class UserRoleHttpContractTest {

    @TestConfiguration(proxyBeanMethods = false)
    @EnableMethodSecurity
    @Import({UserController.class, RoleController.class, AuthorizationInternalController.class,
            UserApplicationService.class, UserPageLocalQuery.class, RoleApplicationService.class,
            AuthorizationQueryApplicationService.class, AdminProperties.class})
    static class Config {}

    @Autowired UserController users;
    @Autowired RoleController roles;
    @Autowired AuthorizationInternalController authorization;
    @MockitoBean UserRepository userRepository;
    @MockitoBean MemberUserReads members;
    @MockitoBean RoleWriteGuard writes;
    @MockitoBean RoleRepository roleRepository;
    @MockitoBean org.springframework.transaction.PlatformTransactionManager transactions;
    @MockitoBean AccountQueryPort accounts;
    @MockitoBean LoginHistoryPort loginHistoryPort;
    @MockitoBean TenantMembershipQuery tenantMembershipQuery;
    @MockitoBean TenantMembershipCommand tenantMembershipCommand;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(users, roles, authorization).build();
    }

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("管理员按用户 ID 分配角色，Auth 按账号 ID 读到权威成员有效角色和用户资料")
    void shouldReflectRoleAssignmentAndDisablementInAuthorizationResponse() throws Exception {
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken("admin", null, "ROLE_admin"));
        var profile = new UserProfile("avatar.png", "ali", "Alice", null, null);
        var user = User.create(42L, "alice", "alice@example.com", profile);
        var role = Role.create("Operator", "operator", null, 1);
        ReflectionTestUtils.setField(user, "id", 7L);
        ReflectionTestUtils.setField(role, "id", 3L);
        when(userRepository.findById(7L)).thenReturn(Optional.of(user));
        when(userRepository.findByAccountId(42L)).thenReturn(Optional.of(user));
        when(roleRepository.findById(3L)).thenReturn(Optional.of(role));
        when(roleRepository.findAllById(Set.of(3L))).thenReturn(List.of(role));
        when(tenantMembershipQuery.findMemberRoleIdsByAccountIds("0", List.of(42L)))
                .thenReturn(Map.of(42L, Set.of(3L)));
        when(tenantMembershipQuery.findMemberRoleIdsByAccountIds("0", Set.of(42L)))
                .thenReturn(Map.of(42L, Set.of(3L)));

        mvc.perform(get("/users/7")).andExpect(status().isOk())
                .andExpect(jsonPath("$.accountId").value(42)).andExpect(jsonPath("$.name").value("Alice"));
        mvc.perform(get("/roles/3")).andExpect(status().isOk()).andExpect(jsonPath("$.roleCode").value("operator"));
        mvc.perform(patch("/users/7/roles").contentType(MediaType.APPLICATION_JSON).content("{\"roleIds\":[3]}"))
                .andExpect(status().isNoContent()).andExpect(content().string(""));
        verify(tenantMembershipCommand).assignMemberRoles("0", 42L, Set.of(3L));
        mvc.perform(get("/users/7/roles")).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(3)).andExpect(jsonPath("$[0].status").value("ENABLE"));
        mvc.perform(get("/internal/authorization/42")).andExpect(status().isOk())
                .andExpect(content().json("""
                        {"name":"Alice","avatar":"avatar.png","roleCodes":["operator"]}
                        """, JsonCompareMode.STRICT));

        mvc.perform(patch("/roles/3/disable")).andExpect(status().isNoContent());
        verify(roleRepository).save(role);
        mvc.perform(get("/internal/authorization/42")).andExpect(status().isOk())
                .andExpect(jsonPath("$.roleCodes").isEmpty());
    }

    @Test
    @DisplayName("没有关联用户资料的账号返回 404")
    void shouldReturnNotFoundForMissingProfile() throws Exception {
        mvc.perform(get("/internal/authorization/404")).andExpect(status().isNotFound())
                .andExpect(content().string(""));
    }

    @Test
    @DisplayName("普通用户不能分配角色或停用角色")
    void shouldRejectRoleChangesByNonAdmin() {
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken("alice", null, "ROLE_user"));
        assertThatThrownBy(() -> users.assignRoles(7L, new AssignRolesRequest(Set.of(3L))))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> roles.disableRole(3L)).isInstanceOf(AccessDeniedException.class);
        verifyNoInteractions(userRepository, roleRepository);
    }
}
