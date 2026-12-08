package com.eagle.system.tenant.interfaces.controller;

import com.eagle.common.dto.EagleUser;
import com.eagle.common.handler.GlobalExceptionHandler;
import com.eagle.common.tenant.TenantContextErrorCode;
import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.common.tenant.TenantProperties;
import com.eagle.common.tenant.TenantRuntime;
import com.eagle.resource.server.config.EagleAuthorizationExpressions;
import com.eagle.system.tenant.application.dto.TenantMemberView;
import com.eagle.system.tenant.application.dto.TenantView;
import com.eagle.system.tenant.application.service.TenantApplicationService;
import com.eagle.system.tenant.application.service.TenantMemberApplicationService;
import com.eagle.system.tenant.domain.model.enums.TenantMemberStatus;
import com.eagle.system.tenant.domain.model.enums.TenantStatus;
import com.eagle.system.tenant.interfaces.dto.request.AddTenantMemberRequest;
import com.eagle.system.tenant.interfaces.dto.request.CreateTenantRequest;
import com.eagle.system.tenant.query.TenantOptionView;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.support.StaticMessageSource;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.web.PageableHandlerMethodArgumentResolver;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.hierarchicalroles.RoleHierarchy;
import org.springframework.security.access.hierarchicalroles.RoleHierarchyImpl;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringJUnitConfig(TenantControllersWebTest.Config.class)
@DisplayName("Tenant Controllers Web 与权限边界测试")
class TenantControllersWebTest {

    @TestConfiguration(proxyBeanMethods = false)
    @EnableMethodSecurity
    @Import({TenantAdminController.class, MyTenantController.class, TenantMemberController.class})
    static class Config {

        @Bean("eagleAuthz")
        EagleAuthorizationExpressions eagleAuthz() {
            return new EagleAuthorizationExpressions();
        }

        @Bean
        RoleHierarchy roleHierarchy() {
            return RoleHierarchyImpl.fromHierarchy("ROLE_super_admin > ROLE_admin\nROLE_admin > ROLE_user");
        }
    }

    @Autowired
    private TenantAdminController tenantAdminController;

    @Autowired
    private MyTenantController myTenantController;

    @Autowired
    private TenantMemberController tenantMemberController;

    @MockitoBean
    private TenantApplicationService tenantApplicationService;

    @MockitoBean
    private TenantMemberApplicationService tenantMemberApplicationService;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(tenantAdminController, myTenantController, tenantMemberController)
                .setControllerAdvice(new GlobalExceptionHandler(new StaticMessageSource()))
                .setCustomArgumentResolvers(
                        new AuthenticationPrincipalArgumentResolver(),
                        new PageableHandlerMethodArgumentResolver())
                .build();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        TenantContextHolder.clear();
        TenantRuntime.reset();
    }

    @Test
    @DisplayName("多租户开启时，TenantAdminController 仅放行 super_admin 且拦截租户 admin")
    void shouldEnforcePlatformAdminOnTenantAdminController() throws Exception {
        TenantProperties props = new TenantProperties();
        props.setEnabled(true);
        TenantRuntime.configureForTest(props);

        SecurityContextHolder.getContext().setAuthentication(
                new TestingAuthenticationToken("tenantAdmin", null, "ROLE_admin"));
        assertThatThrownBy(() -> tenantAdminController.createTenant(
                new CreateTenantRequest("t_acme", "Acme", null, null, null, null, null, null)))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> tenantAdminController.suspendTenant("t_acme"))
                .isInstanceOf(AccessDeniedException.class);
        verifyNoInteractions(tenantApplicationService);

        SecurityContextHolder.getContext().setAuthentication(
                new TestingAuthenticationToken("superAdmin", null, "ROLE_super_admin"));
        TenantView view = new TenantView(1L, "t_acme", "Acme", TenantStatus.ACTIVE,
                null, null, null, null, null, LocalDateTime.now());
        when(tenantApplicationService.createTenant(any())).thenReturn(view);

        mvc.perform(post("/api/tenants")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"tenantId":"t_acme","name":"Acme"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.tenantId").value("t_acme"));

        mvc.perform(post("/api/tenants/t_acme/suspend"))
                .andExpect(status().isNoContent());
        verify(tenantApplicationService).suspendTenant("t_acme");
    }

    @Test
    @DisplayName("/api/tenants/mine 任意登录态可查，未登录抛出 AuthenticationCredentialsNotFoundException")
    void shouldAllowAuthenticatedUserToListMyTenants() throws Exception {
        assertThatThrownBy(() -> myTenantController.listMyTenants(null))
                .isInstanceOf(AuthenticationCredentialsNotFoundException.class);

        EagleUser principal = new EagleUser(
                42L, "alice", "N/A", "Alice", null, null,
                List.of(new SimpleGrantedAuthority("ROLE_user")), "t_acme");
        SecurityContextHolder.getContext().setAuthentication(
                new TestingAuthenticationToken(principal, null, "ROLE_user"));
        when(tenantApplicationService.listMyTenants(42L, "t_acme"))
                .thenReturn(List.of(new TenantOptionView("t_acme", "Acme", true, null, true)));

        mvc.perform(get("/api/tenants/mine"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].tenantId").value("t_acme"))
                .andExpect(jsonPath("$[0].owner").value(true))
                .andExpect(jsonPath("$[0].current").value(true));
    }

    @Test
    @DisplayName("/api/tenant/members 按当前租户执行，缺失租户上下文返回 403")
    void shouldScopeTenantMemberEndpointsToCurrentTenant() throws Exception {
        TenantProperties props = new TenantProperties();
        props.setEnabled(true);
        TenantRuntime.configureForTest(props);

        // 普通用户无权管理租户成员
        SecurityContextHolder.getContext().setAuthentication(
                new TestingAuthenticationToken("alice", null, "ROLE_user"));
        assertThatThrownBy(() -> tenantMemberController.addMember(
                new AddTenantMemberRequest(10L, Set.of(), false)))
                .isInstanceOf(AccessDeniedException.class);

        // 租户管理员但未绑定租户上下文时返回 403 TENANT_CONTEXT_MISSING
        SecurityContextHolder.getContext().setAuthentication(
                new TestingAuthenticationToken("admin", null, "ROLE_admin"));
        mvc.perform(get("/api/tenant/members"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value(TenantContextErrorCode.TENANT_CONTEXT_MISSING.getCode()));

        // 绑定租户上下文后正常按当前租户执行
        TenantContextHolder.setTenantId("t_acme");
        TenantMemberView memberView = new TenantMemberView(
                100L, "t_acme", 42L, TenantMemberStatus.ACTIVE, false, LocalDateTime.now(), null, Set.of(5L));
        when(tenantMemberApplicationService.listMembers(eq("t_acme"), any()))
                .thenReturn(new PageImpl<>(List.of(memberView), PageRequest.of(0, 10), 1));
        when(tenantMemberApplicationService.addMember(eq("t_acme"), any())).thenReturn(memberView);
        when(tenantMemberApplicationService.updateMemberRoles(eq("t_acme"), eq(42L), any())).thenReturn(memberView);

        mvc.perform(get("/api/tenant/members"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].tenantId").value("t_acme"))
                .andExpect(jsonPath("$.content[0].accountId").value(42));

        mvc.perform(post("/api/tenant/members")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"accountId":42,"roleIds":[5],"owner":false}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.accountId").value(42));

        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .put("/api/tenant/members/42/roles")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"roleIds":[5]}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accountId").value(42));

        mvc.perform(delete("/api/tenant/members/42"))
                .andExpect(status().isNoContent());
        verify(tenantMemberApplicationService).removeMember("t_acme", 42L);
    }

    @Test
    @DisplayName("多租户关闭时，TenantAdminController 兼容 admin，TenantMemberController 默认作用租户 0")
    void shouldSupportLegacySingleTenantMode() throws Exception {
        TenantProperties props = new TenantProperties();
        props.setEnabled(false);
        TenantRuntime.configureForTest(props);

        SecurityContextHolder.getContext().setAuthentication(
                new TestingAuthenticationToken("admin", null, "ROLE_admin"));
        TenantView view = new TenantView(1L, "0", "默认租户", TenantStatus.ACTIVE,
                null, null, null, null, null, LocalDateTime.now());
        when(tenantApplicationService.getTenant("0")).thenReturn(view);
        when(tenantMemberApplicationService.listMembers(eq("0"), any()))
                .thenReturn(new PageImpl<>(List.of(), PageRequest.of(0, 10), 0));

        mvc.perform(get("/api/tenants/0"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tenantId").value("0"));

        mvc.perform(get("/api/tenant/members"))
                .andExpect(status().isOk());
        verify(tenantMemberApplicationService).listMembers(eq("0"), any());
    }
}
