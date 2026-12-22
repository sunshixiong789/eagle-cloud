package com.eagle.system.userrole.interfaces.controller;

import com.eagle.common.tenant.TenantProperties;
import com.eagle.common.tenant.TenantRuntime;
import com.eagle.resource.server.config.EagleAuthorizationExpressions;
import com.eagle.system.dictionary.application.dto.DictView;
import com.eagle.system.dictionary.application.service.DictApplicationService;
import com.eagle.system.dictionary.domain.model.Dict;
import com.eagle.system.dictionary.domain.model.enums.DictType;
import com.eagle.system.dictionary.interfaces.controller.DictController;
import com.eagle.system.dictionary.interfaces.dto.request.CreateDictRequest;
import com.eagle.system.operations.application.dto.OnlineUserListView;
import com.eagle.system.operations.application.service.MonitorApplicationService;
import com.eagle.system.operations.interfaces.controller.MonitorController;
import com.eagle.system.userrole.application.service.UserApplicationService;
import com.eagle.system.userrole.domain.model.User;
import com.eagle.system.userrole.interfaces.dto.request.UpdateUserRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.hierarchicalroles.RoleHierarchy;
import org.springframework.security.access.hierarchicalroles.RoleHierarchyImpl;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@SpringJUnitConfig(PlatformAdminSecurityTest.Config.class)
@DisplayName("eagle-system-service 平台级管理员权限双模式收敛测试")
class PlatformAdminSecurityTest {

    @TestConfiguration(proxyBeanMethods = false)
    @EnableMethodSecurity
    @Import({DictController.class, MonitorController.class, UserController.class})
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
    private DictController dictController;
    @Autowired
    private MonitorController monitorController;
    @Autowired
    private UserController userController;

    @MockitoBean
    private DictApplicationService dictApplicationService;
    @MockitoBean
    private MonitorApplicationService monitorApplicationService;
    @MockitoBean
    private UserApplicationService userApplicationService;

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        TenantRuntime.reset();
    }

    private void enableMultiTenancy() {
        TenantProperties props = new TenantProperties();
        props.setEnabled(true);
        TenantRuntime.configureForTest(props);
    }

    private static void authenticateAs(String role) {
        SecurityContextHolder.getContext().setAuthentication(
                new TestingAuthenticationToken("tester", null, role));
    }

    @Test
    @DisplayName("enabled=false 时 ROLE_admin 与 ROLE_super_admin 均可执行平台管理操作")
    void shouldAllowAdminAndSuperAdminWhenMultiTenancyDisabled() {
        when(dictApplicationService.createDict(any()))
                .thenReturn(DictView.of(Dict.create(DictType.USER_GENDER, "性别", null, null)));
        when(monitorApplicationService.listServices()).thenReturn(List.of());
        when(userApplicationService.updateUser(any(), any()))
                .thenReturn(User.create(1L, "alice", null, null));

        for (String role : List.of("ROLE_admin", "ROLE_super_admin")) {
            authenticateAs(role);
            assertThatCode(() -> dictController.createDict(new CreateDictRequest("sys_gender", "性别", null, null)))
                    .doesNotThrowAnyException();
            assertThatCode(() -> monitorController.listServices()).doesNotThrowAnyException();
            assertThatCode(() -> userController.updateUser(1L, new UpdateUserRequest(1L, "A", "a", null, null)))
                    .doesNotThrowAnyException();
        }
    }

    @Test
    @DisplayName("enabled=true 时拦截租户 ROLE_admin 访问平台写/运维端点，放行 ROLE_super_admin 与字典读/租户监控")
    void shouldRestrictPlatformEndpointsToSuperAdminWhenEnabled() {
        enableMultiTenancy();
        when(dictApplicationService.createDict(any()))
                .thenReturn(DictView.of(Dict.create(DictType.USER_GENDER, "性别", null, null)));
        when(dictApplicationService.queryDict(any())).thenReturn(Page.empty());
        when(monitorApplicationService.listServices()).thenReturn(List.of());
        when(monitorApplicationService.listOnlineUsers(0, 50)).thenReturn(new OnlineUserListView(0, List.of()));
        when(userApplicationService.updateUser(any(), any()))
                .thenReturn(User.create(1L, "alice", null, null));

        authenticateAs("ROLE_admin");
        assertThatThrownBy(() -> dictController.createDict(new CreateDictRequest("sys_gender", "性别", null, null)))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> monitorController.listServices())
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> userController.updateUser(1L, new UpdateUserRequest(1L, "A", "a", null, null)))
                .isInstanceOf(AccessDeniedException.class);
        // 数据字典全局读接口与租户在线用户运维接口保留可用
        assertThatCode(() -> dictController.queryDict(Pageable.unpaged())).doesNotThrowAnyException();
        assertThatCode(() -> monitorController.listOnlineUsers(0, 50)).doesNotThrowAnyException();

        authenticateAs("ROLE_super_admin");
        assertThatCode(() -> dictController.createDict(new CreateDictRequest("sys_gender", "性别", null, null)))
                .doesNotThrowAnyException();
        assertThatCode(() -> monitorController.listServices()).doesNotThrowAnyException();
        assertThatCode(() -> userController.updateUser(1L, new UpdateUserRequest(1L, "A", "a", null, null)))
                .doesNotThrowAnyException();
    }
}
