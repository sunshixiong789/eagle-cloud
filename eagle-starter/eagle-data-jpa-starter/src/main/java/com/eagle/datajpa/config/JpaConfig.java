package com.eagle.datajpa.config;

import com.eagle.datajpa.properties.JpaProperties;
import com.eagle.datajpa.tenant.EagleTenantIdentifierResolver;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.context.spi.CurrentTenantIdentifierResolver;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Role;
import org.springframework.data.jpa.repository.config.EnableJpaAuditing;
import org.springframework.orm.jpa.AbstractEntityManagerFactoryBean;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * JPA 自动配置。
 *
 * <ul>
 *   <li>开启 JPA 审计（{@code AuditorAware<Long>} Bean 由 {@link SecurityAuditorAutoConfiguration} 在
 *       Spring Security 存在时按需提供）</li>
 *   <li>注册 Hibernate 7 多租户标识解析器 {@link EagleTenantIdentifierResolver}</li>
 *   <li>根据 {@link JpaProperties} 配置 Hibernate 批量写入、慢 SQL 阈值与多租户解析器等参数</li>
 * </ul>
 *
 * @author eagle
 */
@AutoConfiguration
@EnableJpaAuditing
@ConditionalOnClass(name = "jakarta.persistence.EntityManager")
@EnableConfigurationProperties(JpaProperties.class)
public class JpaConfig {

    /**
     * 注册默认的 Hibernate 7 多租户标识解析器。
     */
    @Bean
    @Role(BeanDefinition.ROLE_INFRASTRUCTURE)
    @ConditionalOnMissingBean(CurrentTenantIdentifierResolver.class)
    public EagleTenantIdentifierResolver eagleTenantIdentifierResolver() {
        return new EagleTenantIdentifierResolver();
    }

    /**
     * 将 {@link JpaProperties} 中的配置及多租户标识解析器应用到 Hibernate SessionFactory。
     *
     * <p>以 {@link BeanPostProcessor} 方式拦截 {@link AbstractEntityManagerFactoryBean}，
     * 在 bean 初始化前注入批量写入、慢 SQL 阈值与 {@code hibernate.tenant_identifier_resolver} 属性。
     * 已通过 {@code spring.jpa.properties.*} 显式设置的属性优先级更高，不会被覆盖。
     */
    @Bean
    @Role(BeanDefinition.ROLE_INFRASTRUCTURE)
    public static BeanPostProcessor eagleHibernatePropertiesConfigurer(
            JpaProperties jpaProperties,
            ObjectProvider<CurrentTenantIdentifierResolver<?>> tenantIdentifierResolverProvider) {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessBeforeInitialization(Object bean, String beanName) throws BeansException {
                if (!(bean instanceof AbstractEntityManagerFactoryBean emfBean)) {
                    return bean;
                }
                Map<String, Object> defaults = new LinkedHashMap<>();
                if (jpaProperties.getBatchSize() > 0) {
                    defaults.put("hibernate.jdbc.batch_size", String.valueOf(jpaProperties.getBatchSize()));
                    defaults.put("hibernate.order_inserts", String.valueOf(jpaProperties.isOrderInserts()));
                    defaults.put("hibernate.order_updates", String.valueOf(jpaProperties.isOrderUpdates()));
                }
                if (jpaProperties.getSlowQueryThresholdMillis() > 0) {
                    defaults.put("hibernate.session.events.log.LOG_QUERIES_SLOWER_THAN_MS",
                            String.valueOf(jpaProperties.getSlowQueryThresholdMillis()));
                }
                CurrentTenantIdentifierResolver<?> resolver = tenantIdentifierResolverProvider.getIfAvailable();
                if (resolver != null) {
                    defaults.put(AvailableSettings.MULTI_TENANT_IDENTIFIER_RESOLVER, resolver);
                }
                // 已有属性优先，仅补充未被用户覆盖的键
                defaults.keySet().removeAll(emfBean.getJpaPropertyMap().keySet());
                if (!defaults.isEmpty()) {
                    emfBean.setJpaPropertyMap(defaults);
                }
                return emfBean;
            }
        };
    }
}
