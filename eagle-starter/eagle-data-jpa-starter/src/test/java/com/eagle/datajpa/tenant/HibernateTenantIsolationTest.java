package com.eagle.datajpa.tenant;

import com.eagle.common.exception.ForbiddenException;
import com.eagle.common.tenant.TenantContextErrorCode;
import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.common.tenant.TenantProperties;
import com.eagle.common.tenant.TenantRuntime;
import com.eagle.datajpa.base.BaseAggregateRoot;
import com.eagle.datajpa.base.TenantAuditableEntity;
import com.eagle.datajpa.base.TenantBaseAggregateRoot;
import com.eagle.datajpa.base.TenantBaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(
        classes = HibernateTenantIsolationTest.TestApp.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
                "spring.datasource.url=jdbc:h2:mem:tenant_isolation_test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
                "spring.datasource.driver-class-name=org.h2.Driver",
                "spring.datasource.username=sa",
                "spring.datasource.password=",
                "spring.jpa.hibernate.ddl-auto=create-drop",
                "spring.jpa.show-sql=false",
                "spring.flyway.enabled=false"
        })
@DisplayName("Hibernate 7 @TenantId 多租户隔离与写保护")
class HibernateTenantIsolationTest {

    @Autowired
    private TenantOrderRepository tenantOrderRepository;

    @Autowired
    private GlobalConfigRepository globalConfigRepository;

    @Autowired
    private TenantSettingRepository tenantSettingRepository;

    @Autowired
    private TenantLineItemRepository tenantLineItemRepository;

    @BeforeEach
    void setUp() {
        TenantContextHolder.clear();
        enableMultiTenancy();
        TenantContextHolder.runIgnoringTenant(() -> {
            tenantOrderRepository.deleteAll();
            tenantSettingRepository.deleteAll();
            tenantLineItemRepository.deleteAll();
        });
        globalConfigRepository.deleteAll();
        TenantContextHolder.clear();
        TenantRuntime.reset();
    }

    @AfterEach
    void tearDown() {
        TenantContextHolder.clear();
        TenantRuntime.reset();
    }

    @Test
    @DisplayName("enabled=false 时保存与查询均落入默认租户 0，跨线程切换上下文仍读写 0")
    void shouldBindDefaultTenantWhenDisabled() throws Exception {
        TenantProperties props = new TenantProperties();
        props.setEnabled(false);
        props.setDefaultTenantId("0");
        TenantRuntime.configureForTest(props);

        TenantOrder order = tenantOrderRepository.save(TenantOrder.create("order-disabled"));
        assertThat(order.getTenantId()).isEqualTo("0");

        TenantOrder crossThreadResult = CompletableFuture.supplyAsync(() ->
                TenantContextHolder.runAsTenant("t9", () -> {
                    TenantOrder created = tenantOrderRepository.save(TenantOrder.create("order-cross-thread"));
                    assertThat(created.getTenantId()).isEqualTo("0");
                    return tenantOrderRepository.findById(order.getId()).orElseThrow();
                })).get();

        assertThat(crossThreadResult.getTenantId()).isEqualTo("0");
        assertThat(tenantOrderRepository.findAll()).hasSize(2);
    }

    @Test
    @DisplayName("enabled=true 时按租户隔离 findById、findAll 与 deleteById")
    void shouldIsolateByTenantOnFindByIdFindAllAndDeleteWhenEnabled() {
        enableMultiTenancy();

        TenantOrder savedT1 = TenantContextHolder.runAsTenant("t1",
                () -> tenantOrderRepository.save(TenantOrder.create("t1-order")));
        assertThat(savedT1.getTenantId()).isEqualTo("t1");

        TenantContextHolder.runAsTenant("t2", () -> {
            assertThat(tenantOrderRepository.findById(savedT1.getId())).isEmpty();
            assertThat(tenantOrderRepository.findAll()).isEmpty();
            tenantOrderRepository.deleteById(savedT1.getId());
        });

        TenantContextHolder.runAsTenant("t1", () -> {
            assertThat(tenantOrderRepository.findById(savedT1.getId()))
                    .isPresent()
                    .get()
                    .extracting(TenantOrder::getOrderNo)
                    .isEqualTo("t1-order");
            assertThat(tenantOrderRepository.findAll()).hasSize(1);
        });
    }

    @Test
    @DisplayName("enabled=true 且未绑定上下文时租户实体读返回空、写抛 TENANT_CONTEXT_MISSING，全局实体不受影响")
    void shouldFailClosedWhenUnboundAndAllowGlobalEntities() {
        enableMultiTenancy();

        TenantOrder savedT1 = TenantContextHolder.runAsTenant("t1",
                () -> tenantOrderRepository.save(TenantOrder.create("t1-only")));

        TenantContextHolder.clear();
        assertThat(tenantOrderRepository.findAll()).isEmpty();
        assertThat(tenantOrderRepository.findById(savedT1.getId())).isEmpty();

        assertThatThrownBy(() -> tenantOrderRepository.save(TenantOrder.create("unbound-write")))
                .isInstanceOf(ForbiddenException.class)
                .satisfies(ex -> assertThat(((ForbiddenException) ex).getErrorCode())
                        .isEqualTo(TenantContextErrorCode.TENANT_CONTEXT_MISSING));

        assertThatThrownBy(() -> TenantContextHolder.runIgnoringTenant(
                () -> tenantOrderRepository.save(TenantOrder.create("ignore-write"))))
                .isInstanceOf(ForbiddenException.class)
                .satisfies(ex -> assertThat(((ForbiddenException) ex).getErrorCode())
                        .isEqualTo(TenantContextErrorCode.TENANT_CONTEXT_MISSING));

        GlobalConfig savedGlobal = globalConfigRepository.save(GlobalConfig.create("site.name", "Eagle"));
        assertThat(globalConfigRepository.findById(savedGlobal.getId())).isPresent();
        assertThat(globalConfigRepository.findAll()).hasSize(1);
    }

    @Test
    @DisplayName("runIgnoringTenant 作用域下 findAll 返回所有租户数据")
    void shouldBypassFilterWhenRunningIgnoringTenant() {
        enableMultiTenancy();

        TenantContextHolder.runAsTenant("t1", () -> tenantOrderRepository.save(TenantOrder.create("o-1")));
        TenantContextHolder.runAsTenant("t2", () -> tenantOrderRepository.save(TenantOrder.create("o-2")));

        List<TenantOrder> all = TenantContextHolder.runIgnoringTenant(() -> tenantOrderRepository.findAll());
        assertThat(all)
                .extracting(TenantOrder::getTenantId)
                .containsExactlyInAnyOrder("t1", "t2");
    }

    @Test
    @DisplayName("TenantAuditableEntity 与 TenantBaseEntity 同样遵守租户隔离且不暴露 setTenantId")
    void shouldSupportTenantAuditableAndBaseEntitiesWithoutPublicSetter() {
        enableMultiTenancy();

        TenantSetting s1 = TenantContextHolder.runAsTenant("t1",
                () -> tenantSettingRepository.save(TenantSetting.create("theme", "dark")));
        TenantLineItem i1 = TenantContextHolder.runAsTenant("t1",
                () -> tenantLineItemRepository.save(TenantLineItem.create("sku-1")));

        assertThat(s1.getTenantId()).isEqualTo("t1");
        assertThat(i1.getTenantId()).isEqualTo("t1");

        TenantContextHolder.runAsTenant("t2", () -> {
            assertThat(tenantSettingRepository.findAll()).isEmpty();
            assertThat(tenantLineItemRepository.findAll()).isEmpty();
        });

        assertThat(hasPublicSetter(TenantBaseAggregateRoot.class)).isFalse();
        assertThat(hasPublicSetter(TenantAuditableEntity.class)).isFalse();
        assertThat(hasPublicSetter(TenantBaseEntity.class)).isFalse();
    }

    private static boolean hasPublicSetter(Class<?> clazz) {
        return Arrays.stream(clazz.getMethods())
                .map(Method::getName)
                .anyMatch("setTenantId"::equals);
    }

    private static void enableMultiTenancy() {
        TenantProperties props = new TenantProperties();
        props.setEnabled(true);
        props.setDefaultTenantId("0");
        TenantRuntime.configureForTest(props);
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @EntityScan(basePackageClasses = HibernateTenantIsolationTest.class)
    @EnableJpaRepositories(basePackageClasses = HibernateTenantIsolationTest.class, considerNestedRepositories = true)
    static class TestApp {
    }

    @Entity
    @Table(name = "test_tenant_order")
    static class TenantOrder extends TenantBaseAggregateRoot<TenantOrder> {

        @Column(nullable = false)
        private String orderNo;

        protected TenantOrder() {
        }

        static TenantOrder create(String orderNo) {
            TenantOrder order = new TenantOrder();
            order.orderNo = orderNo;
            return order;
        }

        String getOrderNo() {
            return orderNo;
        }
    }

    @Entity
    @Table(name = "test_global_config")
    static class GlobalConfig extends BaseAggregateRoot<GlobalConfig> {

        @Column(nullable = false)
        private String configKey;

        @Column(nullable = false)
        private String configValue;

        protected GlobalConfig() {
        }

        static GlobalConfig create(String key, String value) {
            GlobalConfig config = new GlobalConfig();
            config.configKey = key;
            config.configValue = value;
            return config;
        }

        String getConfigKey() {
            return configKey;
        }

        String getConfigValue() {
            return configValue;
        }
    }

    @Entity
    @Table(name = "test_tenant_setting")
    static class TenantSetting extends TenantAuditableEntity {

        @Column(nullable = false)
        private String settingKey;

        @Column(nullable = false)
        private String settingValue;

        protected TenantSetting() {
        }

        static TenantSetting create(String key, String value) {
            TenantSetting setting = new TenantSetting();
            setting.settingKey = key;
            setting.settingValue = value;
            return setting;
        }

        String getSettingKey() {
            return settingKey;
        }

        String getSettingValue() {
            return settingValue;
        }
    }

    @Entity
    @Table(name = "test_tenant_line_item")
    static class TenantLineItem extends TenantBaseEntity {

        @Column(nullable = false)
        private String skuCode;

        protected TenantLineItem() {
        }

        static TenantLineItem create(String skuCode) {
            TenantLineItem item = new TenantLineItem();
            item.skuCode = skuCode;
            return item;
        }

        String getSkuCode() {
            return skuCode;
        }
    }

    interface TenantOrderRepository extends JpaRepository<TenantOrder, Long> {
    }

    interface GlobalConfigRepository extends JpaRepository<GlobalConfig, Long> {
    }

    interface TenantSettingRepository extends JpaRepository<TenantSetting, Long> {
    }

    interface TenantLineItemRepository extends JpaRepository<TenantLineItem, Long> {
    }
}
