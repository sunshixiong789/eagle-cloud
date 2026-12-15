package com.eagle.system.tenant.application.service;

import com.eagle.common.exception.DomainException;
import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.common.tenant.TenantProperties;
import com.eagle.common.tenant.TenantRuntime;
import com.eagle.datajpa.config.JpaConfig;
import com.eagle.datajpa.tenant.JpaTenantScope;
import com.eagle.system.tenant.application.command.CreateTenantCommand;
import com.eagle.system.tenant.domain.model.Tenant;
import com.eagle.system.tenant.domain.model.TenantMember;
import com.eagle.system.tenant.domain.port.TenantAccountLifecyclePort;
import com.eagle.system.tenant.domain.port.TenantRoleProvisioningPort;
import com.eagle.system.tenant.domain.repository.TenantMemberRepository;
import com.eagle.system.tenant.domain.repository.TenantRepository;
import com.eagle.system.userrole.domain.model.Role;
import com.eagle.system.userrole.domain.repository.RoleRepository;
import com.eagle.system.userrole.infrastructure.adapter.TenantRoleProvisioningAdapter;
import com.eagle.system.userrole.infrastructure.adapter.TenantRoleValidationAdapter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.data.jpa.autoconfigure.DataJpaRepositoriesAutoConfiguration;
import org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.transaction.autoconfigure.TransactionAutoConfiguration;
import org.springframework.boot.transaction.autoconfigure.TransactionManagerCustomizationAutoConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(
        classes = TenantProvisioningTransactionTest.TestApp.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
                "spring.datasource.url=jdbc:h2:mem:tenant_provisioning_tx;DB_CLOSE_DELAY=-1",
                "spring.datasource.driver-class-name=org.h2.Driver",
                "spring.datasource.username=sa",
                "spring.datasource.password=",
                "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
                "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect",
                "spring.jpa.hibernate.ddl-auto=create-drop",
                "spring.jpa.show-sql=false",
                "spring.flyway.enabled=false",
                "spring.main.banner-mode=off",
                "logging.level.org.hibernate.SQL=OFF",
                "logging.level.org.hibernate.orm.jdbc.bind=OFF"
        })
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@DisplayName("租户创建单事务原子初始化与失败回滚验证")
class TenantProvisioningTransactionTest {

    @MockitoBean
    private TenantAccountLifecyclePort accountLifecycle;

    @Autowired
    private TenantApplicationService tenantApplicationService;

    @Autowired
    private TenantRepository tenantRepository;

    @Autowired
    private TenantMemberRepository tenantMemberRepository;

    @Autowired
    private RoleRepository roleRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private TenantRoleValidationAdapter roleValidation;

    @Autowired
    private TenantRoleProvisioningPort provisioningPort;

    @BeforeEach
    void setUp() {
        TenantProperties props = new TenantProperties();
        props.setEnabled(true);
        TenantRuntime.configureForTest(props);

        TenantContextHolder.runIgnoringTenant(() -> {
            new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                tenantMemberRepository.deleteAll();
                tenantRepository.deleteAll();
                roleRepository.deleteAll();
            });
        });
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
        TenantRuntime.reset();
    }

    @Test
    @DisplayName("单租户创建的两个业务租户各自持有角色，开启多租户后 Owner 权限仍有效")
    void shouldKeepTenantRolesIsolatedWhenProvisionedBeforeEnablingMultiTenancy() {
        TenantRuntime.reset();
        for (String id : List.of("t_first", "t_second")) {
            tenantApplicationService.createTenant(new CreateTenantCommand(id, id, null, null, null, null, 1, 99L));
        }
        assertThat(roleRepository.findAll()).isEmpty();
        var firstRoles = tenantMemberRepository.findByTenantIdAndAccountIdWithRoles("t_first", 99L)
                .orElseThrow().getRoleIds();
        var secondRoles = tenantMemberRepository.findByTenantIdAndAccountIdWithRoles("t_second", 99L)
                .orElseThrow().getRoleIds();
        assertThat(firstRoles).hasSize(1).doesNotContainAnyElementsOf(secondRoles);
        roleValidation.validateRolesForTenant("t_first", firstRoles);
        assertThatThrownBy(() -> roleValidation.validateRolesForTenant("t_second", firstRoles))
                .isInstanceOf(DomainException.class);

        TenantProperties props = new TenantProperties();
        props.setEnabled(true);
        TenantRuntime.configureForTest(props);
        for (String id : List.of("t_first", "t_second")) {
            TenantContextHolder.runAsTenant(id, () -> {
                assertThat(roleRepository.findAll()).extracting(Role::getRoleCode)
                        .containsExactlyInAnyOrder("admin", "user");
                var admin = roleRepository.findByRoleCode("admin").orElseThrow();
                var owner = tenantMemberRepository.findByTenantIdAndAccountIdWithRoles(id, 99L).orElseThrow();
                assertThat(owner.isOwner()).isTrue();
                assertThat(owner.getRoleIds()).containsExactly(admin.getId());
            });
        }
    }

    @Test
    @DisplayName("平台管理员在默认租户上下文创建业务租户时，租户、隔离默认角色与 Owner admin 权限在同一事务内原子生效")
    void shouldAtomicallyCreateTenantRolesAndOwnerInSingleTransaction() {
        TenantContextHolder.runAsTenant("0", () -> tenantApplicationService.createTenant(
                new CreateTenantCommand("t_acme", "Acme Corp", null, null, null, null, 20, 88L)));

        assertThat(tenantRepository.findByTenantId("t_acme")).isPresent();

        List<Role> acmeRoles = TenantContextHolder.runAsTenant("t_acme",
                () -> new TransactionTemplate(transactionManager).execute(status -> roleRepository.findAll()));
        assertThat(acmeRoles)
                .extracting(Role::getRoleCode)
                .containsExactlyInAnyOrder("admin", "user")
                .doesNotContain("super_admin");
        assertThat(acmeRoles)
                .extracting(Role::getTenantId)
                .containsOnly("t_acme");

        // 默认租户下不应被污染写入新租户角色
        List<Role> defaultRoles = TenantContextHolder.runAsTenant("0",
                () -> new TransactionTemplate(transactionManager).execute(status -> roleRepository.findAll()));
        assertThat(defaultRoles).isEmpty();

        Long acmeAdminRoleId = acmeRoles.stream()
                .filter(role -> "admin".equals(role.getRoleCode()))
                .map(Role::getId)
                .findFirst()
                .orElseThrow();
        TenantMember owner = tenantMemberRepository.findByTenantIdAndAccountIdWithRoles("t_acme", 88L)
                .orElseThrow();
        assertThat(owner.isOwner()).isTrue();
        assertThat(owner.getRoleIds()).containsExactly(acmeAdminRoleId);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("单租户与多租户模式预置角色后发生异常时，租户、角色与成员全部回滚且可重试")
    void shouldRollbackTenantAndMemberWhenRoleProvisioningFails(boolean multiTenant) {
        TenantProperties props = new TenantProperties();
        props.setEnabled(multiTenant);
        TenantRuntime.configureForTest(props);
        TenantRoleProvisioningPort failingPort = tenantId -> {
            provisioningPort.provisionDefaultRolesAndGetAdminRoleId(tenantId);
            throw new IllegalStateException("simulated role provisioning failure");
        };
        TenantApplicationService failingService = new TenantApplicationService(
                tenantRepository,
                tenantMemberRepository,
                accountLifecycle,
                Optional.of(failingPort),
                Optional.of(transactionManager));

        assertThatThrownBy(() -> TenantContextHolder.runAsTenant("0", () -> failingService.createTenant(
                new CreateTenantCommand("t_retry", "Retry Corp", null, null, null, null, null, 99L))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("simulated role provisioning failure");

        // 租户与 Owner 均已回滚，不会留下“租户存在但无角色/Owner 无 admin”的状态
        assertThat(tenantRepository.findByTenantId("t_retry")).isEmpty();
        assertThat(tenantMemberRepository.findByTenantIdAndAccountId("t_retry", 99L)).isEmpty();

        long remaining = JpaTenantScope.call("t_retry", roleRepository::count);
        assertThat(remaining).isZero();

        // 随后正常重试可直接成功
        TenantContextHolder.runAsTenant("0", () -> tenantApplicationService.createTenant(
                new CreateTenantCommand("t_retry", "Retry Corp", null, null, null, null, null, 99L)));
        TenantMember owner = tenantMemberRepository.findByTenantIdAndAccountIdWithRoles("t_retry", 99L)
                .orElseThrow();
        assertThat(owner.getRoleIds()).hasSize(1);
    }

    @SpringBootConfiguration
    @ImportAutoConfiguration({
            DataSourceAutoConfiguration.class,
            HibernateJpaAutoConfiguration.class,
            DataJpaRepositoriesAutoConfiguration.class,
            TransactionManagerCustomizationAutoConfiguration.class,
            TransactionAutoConfiguration.class,
            JpaConfig.class
    })
    @EntityScan(basePackageClasses = {Tenant.class, Role.class})
    @EnableJpaRepositories(basePackageClasses = {TenantRepository.class, RoleRepository.class})
    @Import({TenantApplicationService.class, TenantRoleProvisioningAdapter.class, TenantRoleValidationAdapter.class})
    static class TestApp {
    }
}
