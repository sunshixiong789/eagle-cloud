package com.eagle.system.tenant.application.service;

import com.eagle.common.exception.ConflictException;
import com.eagle.common.exception.DomainException;
import com.eagle.common.exception.NotFoundException;
import com.eagle.common.tenant.TenantContextErrorCode;
import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.common.tenant.TenantRuntime;
import com.eagle.system.tenant.application.command.CreateTenantCommand;
import com.eagle.system.tenant.application.command.UpdateTenantCommand;
import com.eagle.system.tenant.application.dto.TenantView;
import com.eagle.system.tenant.domain.model.Tenant;
import com.eagle.system.tenant.domain.model.TenantMember;
import com.eagle.system.tenant.domain.model.enums.TenantErrorCode;
import com.eagle.system.tenant.domain.model.enums.TenantMemberStatus;
import com.eagle.system.tenant.domain.model.enums.TenantStatus;
import com.eagle.system.tenant.domain.port.TenantAccountLifecyclePort;
import com.eagle.system.tenant.domain.port.TenantRoleProvisioningPort;
import com.eagle.system.tenant.domain.repository.TenantMemberRepository;
import com.eagle.system.tenant.domain.repository.TenantRepository;
import com.eagle.system.tenant.query.TenantOptionView;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("TenantApplicationService 单元测试")
class TenantApplicationServiceTest {

    @Mock
    private TenantAccountLifecyclePort accountLifecycle;

    @Mock
    private TenantRepository tenantRepository;

    @Mock
    private TenantMemberRepository tenantMemberRepository;

    @Mock
    private TenantRoleProvisioningPort tenantRoleProvisioningPort;

    private TenantApplicationService service;

    @BeforeEach
    void setUp() {
        service = new TenantApplicationService(
                tenantRepository,
                tenantMemberRepository,
                accountLifecycle,
                Optional.of(tenantRoleProvisioningPort),
                Optional.empty());
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
        TenantRuntime.reset();
    }

    @Test
    @DisplayName("初始 Owner 已注销时，在建租户和预置角色前拒绝创建")
    void shouldRejectTenantCreationWhenInitialOwnerDeleted() {
        doThrow(NotFoundException.class).when(accountLifecycle).lockForMembership(42L);
        var command = new CreateTenantCommand("t_acme", "Acme", null, null, null, null, 2, 42L);

        assertThatThrownBy(() -> service.createTenant(command)).isInstanceOf(NotFoundException.class);
        verifyNoInteractions(tenantRepository, tenantMemberRepository, tenantRoleProvisioningPort);
    }

    @Test
    @DisplayName("createTenant：在目标租户上下文内同步预置默认角色并将 admin 角色原子绑定到初始 Owner")
    void shouldCreateTenantProvisionRolesAndBindOwnerAdminRole() {
        CreateTenantCommand cmd = new CreateTenantCommand(
                "t_acme", "Acme Corp", "acme.example.com", "Alice", "13800000000", null, 50, 88L);
        when(tenantRepository.existsByTenantId("t_acme")).thenReturn(false);
        when(tenantRepository.existsByDomain("acme.example.com")).thenReturn(false);
        when(tenantRepository.save(any(Tenant.class))).thenAnswer(inv -> inv.getArgument(0));
        when(tenantRoleProvisioningPort.provisionDefaultRolesAndGetAdminRoleId("t_acme")).thenAnswer(inv -> {
            assertThat(TenantContextHolder.getTenantId()).isEqualTo("t_acme");
            return 101L;
        });

        TenantView view = service.createTenant(cmd);

        assertThat(view.tenantId()).isEqualTo("t_acme");
        assertThat(view.name()).isEqualTo("Acme Corp");
        assertThat(view.status()).isEqualTo(TenantStatus.ACTIVE);
        assertThat(TenantContextHolder.getTenantId()).isNull();

        ArgumentCaptor<TenantMember> memberCaptor = ArgumentCaptor.forClass(TenantMember.class);
        verify(tenantMemberRepository).save(memberCaptor.capture());
        assertThat(memberCaptor.getValue().getTenantId()).isEqualTo("t_acme");
        assertThat(memberCaptor.getValue().getAccountId()).isEqualTo(88L);
        assertThat(memberCaptor.getValue().isOwner()).isTrue();
        assertThat(memberCaptor.getValue().getRoleIds()).containsExactly(101L);
    }

    @Test
    @DisplayName("createTenant：角色预置失败或缺失端口实现时中止创建且不保存空角色 Owner")
    void shouldFailCreateTenantWhenRoleProvisioningFails() {
        CreateTenantCommand cmd = new CreateTenantCommand(
                "t_fail", "Fail Corp", null, null, null, null, null, 88L);
        when(tenantRepository.existsByTenantId("t_fail")).thenReturn(false);
        when(tenantRepository.save(any(Tenant.class))).thenAnswer(inv -> inv.getArgument(0));
        when(tenantRoleProvisioningPort.provisionDefaultRolesAndGetAdminRoleId("t_fail"))
                .thenThrow(new IllegalStateException("seed failed"));

        assertThatThrownBy(() -> service.createTenant(cmd))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("seed failed");
        verify(tenantMemberRepository, never()).save(any());

        TenantApplicationService serviceWithoutPort = new TenantApplicationService(
                tenantRepository, tenantMemberRepository, accountLifecycle, Optional.empty(), Optional.empty());
        assertThatThrownBy(() -> serviceWithoutPort.createTenant(cmd))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("TenantRoleProvisioningPort");
        verify(tenantMemberRepository, never()).save(any());
    }

    @Test
    @DisplayName("createTenant：编码非法、重复编码或重复域名应被拦截")
    void shouldRejectInvalidOrDuplicateTenantOnCreate() {
        assertThatThrownBy(() -> service.createTenant(
                new CreateTenantCommand("__ROOT__", "Bad", null, null, null, null, null, null)))
                .isInstanceOf(DomainException.class)
                .extracting(e -> ((DomainException) e).getErrorCode())
                .isEqualTo(TenantContextErrorCode.TENANT_ID_INVALID);

        when(tenantRepository.existsByTenantId("t_dup")).thenReturn(true);
        assertThatThrownBy(() -> service.createTenant(
                new CreateTenantCommand("t_dup", "Dup", null, null, null, null, null, null)))
                .isInstanceOf(ConflictException.class)
                .extracting(e -> ((ConflictException) e).getErrorCode())
                .isEqualTo(TenantErrorCode.TENANT_ALREADY_EXISTS);

        when(tenantRepository.existsByTenantId("t_new")).thenReturn(false);
        when(tenantRepository.existsByDomain("dup.example.com")).thenReturn(true);
        assertThatThrownBy(() -> service.createTenant(
                new CreateTenantCommand("t_new", "New", "dup.example.com", null, null, null, null, null)))
                .isInstanceOf(ConflictException.class)
                .extracting(e -> ((ConflictException) e).getErrorCode())
                .isEqualTo(TenantErrorCode.TENANT_DOMAIN_EXISTS);
        verify(tenantRepository, never()).save(any());
        verify(tenantRoleProvisioningPort, never()).provisionDefaultRolesAndGetAdminRoleId(any());
    }

    @Test
    @DisplayName("updateTenant / suspendTenant / activateTenant：正确维护生命周期与域名冲突")
    void shouldUpdateSuspendAndActivateTenant() {
        Tenant tenant = Tenant.create("t_acme", "Acme", "old.example.com", null, null, null, 20, null);
        when(tenantRepository.findByTenantIdForUpdate("t_acme")).thenReturn(Optional.of(tenant));
        when(tenantRepository.existsByDomainAndTenantIdNot("taken.example.com", "t_acme")).thenReturn(true);

        assertThatThrownBy(() -> service.updateTenant("t_acme",
                new UpdateTenantCommand("Acme2", "taken.example.com", null, null, null, null)))
                .isInstanceOf(ConflictException.class)
                .extracting(e -> ((ConflictException) e).getErrorCode())
                .isEqualTo(TenantErrorCode.TENANT_DOMAIN_EXISTS);

        when(tenantRepository.existsByDomainAndTenantIdNot("new.example.com", "t_acme")).thenReturn(false);
        when(tenantRepository.save(tenant)).thenReturn(tenant);
        TenantView updated = service.updateTenant("t_acme",
                new UpdateTenantCommand("Acme2", "new.example.com", "Bob", null, null, 100));
        assertThat(updated.name()).isEqualTo("Acme2");
        assertThat(updated.domain()).isEqualTo("new.example.com");
        assertThat(updated.maxMembers()).isEqualTo(100);

        service.suspendTenant("t_acme");
        assertThat(tenant.getStatus()).isEqualTo(TenantStatus.SUSPENDED);

        service.activateTenant("t_acme");
        assertThat(tenant.getStatus()).isEqualTo(TenantStatus.ACTIVE);

        when(tenantRepository.findByTenantId("t_missing")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.getTenant("t_missing"))
                .isInstanceOf(NotFoundException.class)
                .extracting(e -> ((NotFoundException) e).getErrorCode())
                .isEqualTo(TenantErrorCode.TENANT_NOT_FOUND);
    }

    @Test
    @DisplayName("listMyTenants：过滤不可用租户并按 lastActiveAt DESC -> 默认租户 0 -> joinedAt ASC 排序")
    void shouldListAvailableMyTenantsInPriorityOrder() {
        Tenant t0 = Tenant.createDefault("0", "默认租户");
        Tenant t1 = Tenant.create("t_one", "One", null, null, null, null, null, null);
        Tenant tSusp = Tenant.create("t_susp", "Susp", null, null, null, null, null, null);
        tSusp.suspend();

        TenantMember m0 = TenantMember.create("0", 42L, false, Set.of());
        TenantMember m1 = TenantMember.create("t_one", 42L, true, Set.of(1L));
        TenantMember mSusp = TenantMember.create("t_susp", 42L, false, Set.of());
        m1.touchLastActive(LocalDateTime.now().minusMinutes(5));
        mSusp.touchLastActive(LocalDateTime.now());

        when(tenantMemberRepository.findByAccountIdAndStatus(42L, TenantMemberStatus.ACTIVE))
                .thenReturn(List.of(m0, m1, mSusp));
        when(tenantRepository.findByTenantIdIn(any())).thenReturn(List.of(t0, t1, tSusp));

        List<TenantOptionView> options = service.listMyTenants(42L, "t_one");

        assertThat(options).hasSize(2);
        assertThat(options.get(0).tenantId()).isEqualTo("t_one");
        assertThat(options.get(0).owner()).isTrue();
        assertThat(options.get(0).current()).isTrue();
        assertThat(options.get(1).tenantId()).isEqualTo("0");
        assertThat(options.get(1).current()).isFalse();
    }

    @Test
    @DisplayName("建租户只映射已知唯一约束，保留角色初始化等其他数据库失败")
    void shouldTranslateOnlyTenantDuplicatesWhenTransactionFails() {
        var request = new CreateTenantCommand("t_acme", "Acme", null, null, null, null, 2, null);
        for (var key : List.of("uk_tenant_tenant_id", "uk_tenant_domain", "uk_role_tenant_code", "other")) {
            var sql = new java.sql.SQLException("fixture", key.equals("other") ? "23503" : "23505");
            var failure = new IllegalStateException(new org.hibernate.exception.ConstraintViolationException(
                    "fixture", sql, key.equals("other") ? "uk_tenant_domain" : key));
            doThrow(failure).when(tenantRepository).save(any(Tenant.class));
            var thrown = assertThatThrownBy(() -> service.createTenant(request));
            if (key.startsWith("uk_tenant_")) {
                thrown.isInstanceOf(ConflictException.class)
                        .extracting(e -> ((ConflictException) e).getErrorCode()).isEqualTo(
                                key.endsWith("_id") ? TenantErrorCode.TENANT_ALREADY_EXISTS : TenantErrorCode.TENANT_DOMAIN_EXISTS);
            } else {
                thrown.isSameAs(failure);
            }
        }
    }

    @Test
    @DisplayName("更新租户域名并发冲突时映射为 TENANT_DOMAIN_EXISTS 409，并透传其他数据库异常")
    void shouldTranslateDomainDuplicateWhenUpdatingTenant() {
        var txManager = org.mockito.Mockito.mock(org.springframework.transaction.PlatformTransactionManager.class);
        when(txManager.getTransaction(any())).thenReturn(new org.springframework.transaction.support.SimpleTransactionStatus());
        var txService = new TenantApplicationService(
                tenantRepository, tenantMemberRepository, accountLifecycle,
                Optional.of(tenantRoleProvisioningPort), Optional.of(txManager));

        Tenant tenant = Tenant.create("t_acme", "Acme", null, null, null, null, 10, null);
        when(tenantRepository.findByTenantIdForUpdate("t_acme")).thenReturn(Optional.of(tenant));
        when(tenantRepository.existsByDomainAndTenantIdNot("dup.acme.io", "t_acme")).thenReturn(false);

        var dupSql = new java.sql.SQLException("duplicate", "23505");
        var dupFailure = new IllegalStateException(new org.hibernate.exception.ConstraintViolationException(
                "duplicate", dupSql, "uk_tenant_domain"));
        doThrow(dupFailure).when(tenantRepository).save(any(Tenant.class));

        var command = new com.eagle.system.tenant.application.command.UpdateTenantCommand(
                "Acme", "dup.acme.io", null, null, null, 10);
        assertThatThrownBy(() -> txService.updateTenant("t_acme", command))
                .isInstanceOf(ConflictException.class)
                .extracting(e -> ((ConflictException) e).getErrorCode())
                .isEqualTo(TenantErrorCode.TENANT_DOMAIN_EXISTS);

        var idDup = new IllegalStateException(new org.hibernate.exception.ConstraintViolationException(
                "duplicate", dupSql, "uk_tenant_tenant_id"));
        doThrow(idDup).when(tenantRepository).save(any(Tenant.class));
        assertThatThrownBy(() -> service.updateTenant("t_acme", command))
                .isInstanceOf(ConflictException.class)
                .extracting(e -> ((ConflictException) e).getErrorCode())
                .isEqualTo(TenantErrorCode.TENANT_ALREADY_EXISTS);

        var unknownConstraint = new IllegalStateException(new org.hibernate.exception.ConstraintViolationException(
                "other", dupSql, null));
        doThrow(unknownConstraint).when(tenantRepository).save(any(Tenant.class));
        assertThatThrownBy(() -> service.updateTenant("t_acme", command))
                .isSameAs(unknownConstraint);

        var fkFailure = new IllegalStateException(new org.hibernate.exception.ConstraintViolationException(
                "fk", new java.sql.SQLException("fk", "23503"), "uk_tenant_domain"));
        doThrow(fkFailure).when(tenantRepository).save(any(Tenant.class));
        assertThatThrownBy(() -> service.updateTenant("t_acme", command))
                .isSameAs(fkFailure);
    }
}
