package com.eagle.datajpa.config;

import com.eagle.datajpa.properties.JpaProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link JpaConfig} 与 {@link JpaProperties} 单元测试。
 */
@DisplayName("JpaConfig")
class JpaConfigTest {

    private final JpaConfig jpaConfig = new JpaConfig();

    @Test
    @DisplayName("默认注入 Hibernate 批处理与慢 SQL 阈值，且不覆盖已有配置")
    void shouldConfigureHibernateDefaultsWithoutOverridingExplicitProperties() {
        JpaProperties props = new JpaProperties();
        props.setBatchSize(50);
        props.setOrderInserts(true);
        props.setOrderUpdates(false);
        props.setSlowQueryThresholdMillis(1500);

        BeanPostProcessor postProcessor = jpaConfig.eagleHibernatePropertiesConfigurer(props);
        LocalContainerEntityManagerFactoryBean emfBean = new LocalContainerEntityManagerFactoryBean();
        emfBean.setJpaPropertyMap(Map.of("hibernate.jdbc.batch_size", "200"));

        Object processed = postProcessor.postProcessBeforeInitialization(emfBean, "entityManagerFactory");
        assertThat(processed).isSameAs(emfBean);
        assertThat(emfBean.getJpaPropertyMap())
                .containsEntry("hibernate.jdbc.batch_size", "200")
                .containsEntry("hibernate.order_inserts", "true")
                .containsEntry("hibernate.order_updates", "false")
                .containsEntry("hibernate.session.events.log.LOG_QUERIES_SLOWER_THAN_MS", "1500");
    }

    @Test
    @DisplayName("非 EntityManagerFactoryBean 原样返回；batchSize=0 时不注入批处理参数")
    void shouldSkipNonEmfBeansAndDisabledOptions() {
        JpaProperties props = new JpaProperties();
        props.setBatchSize(0);
        props.setSlowQueryThresholdMillis(0);

        BeanPostProcessor postProcessor = jpaConfig.eagleHibernatePropertiesConfigurer(props);
        Object plain = new Object();
        assertThat(postProcessor.postProcessBeforeInitialization(plain, "other")).isSameAs(plain);

        LocalContainerEntityManagerFactoryBean emfBean = new LocalContainerEntityManagerFactoryBean();
        postProcessor.postProcessBeforeInitialization(emfBean, "entityManagerFactory");
        assertThat(emfBean.getJpaPropertyMap()).isEmpty();
    }
}
