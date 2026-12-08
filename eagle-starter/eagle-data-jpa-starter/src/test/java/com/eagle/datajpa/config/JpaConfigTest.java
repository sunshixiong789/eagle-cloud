package com.eagle.datajpa.config;

import com.eagle.datajpa.properties.JpaProperties;
import com.eagle.datajpa.tenant.EagleTenantIdentifierResolver;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.context.spi.CurrentTenantIdentifierResolver;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;

/**
 * {@link JpaConfig} 与 {@link JpaProperties} 单元测试。
 */
@DisplayName("JpaConfig")
class JpaConfigTest {

    private final JpaConfig jpaConfig = new JpaConfig();

    @Test
    @DisplayName("默认注入 Hibernate 批处理、慢 SQL 阈值与多租户解析器，且不覆盖已有配置")
    void shouldConfigureHibernateDefaultsWithoutOverridingExplicitProperties() {
        JpaProperties props = new JpaProperties();
        props.setBatchSize(50);
        props.setOrderInserts(true);
        props.setOrderUpdates(false);
        props.setSlowQueryThresholdMillis(1500);
        EagleTenantIdentifierResolver resolver = jpaConfig.eagleTenantIdentifierResolver();

        BeanPostProcessor postProcessor = JpaConfig.eagleHibernatePropertiesConfigurer(props, providerOf(resolver));
        LocalContainerEntityManagerFactoryBean emfBean = new LocalContainerEntityManagerFactoryBean();
        emfBean.setJpaPropertyMap(Map.of("hibernate.jdbc.batch_size", "200"));

        Object processed = postProcessor.postProcessBeforeInitialization(emfBean, "entityManagerFactory");
        assertThat(processed).isSameAs(emfBean);
        assertThat(emfBean.getJpaPropertyMap())
                .containsEntry("hibernate.jdbc.batch_size", "200")
                .containsEntry("hibernate.order_inserts", "true")
                .containsEntry("hibernate.order_updates", "false")
                .containsEntry("hibernate.session.events.log.LOG_QUERIES_SLOWER_THAN_MS", "1500")
                .containsEntry(AvailableSettings.MULTI_TENANT_IDENTIFIER_RESOLVER, resolver);
    }

    @Test
    @DisplayName("非 EntityManagerFactoryBean 原样返回；batchSize=0 时不注入批处理参数，且不覆盖显式租户解析器")
    void shouldSkipNonEmfBeansAndDisabledOptions() {
        JpaProperties props = new JpaProperties();
        props.setBatchSize(0);
        props.setSlowQueryThresholdMillis(0);
        EagleTenantIdentifierResolver resolver = jpaConfig.eagleTenantIdentifierResolver();

        BeanPostProcessor postProcessor = JpaConfig.eagleHibernatePropertiesConfigurer(props, providerOf(resolver));
        Object plain = new Object();
        assertThat(postProcessor.postProcessBeforeInitialization(plain, "other")).isSameAs(plain);

        LocalContainerEntityManagerFactoryBean emfBean = new LocalContainerEntityManagerFactoryBean();
        postProcessor.postProcessBeforeInitialization(emfBean, "entityManagerFactory");
        assertThat(emfBean.getJpaPropertyMap())
                .doesNotContainKey("hibernate.jdbc.batch_size")
                .doesNotContainKey("hibernate.order_inserts")
                .doesNotContainKey("hibernate.order_updates")
                .doesNotContainKey("hibernate.session.events.log.LOG_QUERIES_SLOWER_THAN_MS")
                .containsEntry(AvailableSettings.MULTI_TENANT_IDENTIFIER_RESOLVER, resolver);

        LocalContainerEntityManagerFactoryBean customEmf = new LocalContainerEntityManagerFactoryBean();
        EagleTenantIdentifierResolver customResolver = new EagleTenantIdentifierResolver();
        customEmf.setJpaPropertyMap(Map.of(AvailableSettings.MULTI_TENANT_IDENTIFIER_RESOLVER, customResolver));
        postProcessor.postProcessBeforeInitialization(customEmf, "entityManagerFactory");
        assertThat(customEmf.getJpaPropertyMap())
                .containsEntry(AvailableSettings.MULTI_TENANT_IDENTIFIER_RESOLVER, customResolver);

        BeanPostProcessor noResolverPostProcessor =
                JpaConfig.eagleHibernatePropertiesConfigurer(props, providerOf(null));
        LocalContainerEntityManagerFactoryBean noResolverEmf = new LocalContainerEntityManagerFactoryBean();
        noResolverPostProcessor.postProcessBeforeInitialization(noResolverEmf, "entityManagerFactory");
        assertThat(noResolverEmf.getJpaPropertyMap()).isEmpty();
    }

    @SuppressWarnings("unchecked")
    private static ObjectProvider<CurrentTenantIdentifierResolver<?>> providerOf(
            CurrentTenantIdentifierResolver<?> resolver) {
        ObjectProvider<CurrentTenantIdentifierResolver<?>> provider = mock(ObjectProvider.class);
        doReturn(resolver).when(provider).getIfAvailable();
        return provider;
    }
}
