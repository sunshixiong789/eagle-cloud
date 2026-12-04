package com.eagle.outbox;

import io.micrometer.core.instrument.binder.MeterBinder;
import io.namastack.outbox.JdbcTableNameResolver;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.time.Clock;

/**
 * Outbox 自动配置：装配保留期清理任务与延迟指标。
 */
@AutoConfiguration(afterName = "io.namastack.outbox.config.JdbcOutboxAutoConfiguration")
@ConditionalOnClass({JdbcTableNameResolver.class, JdbcClient.class, TransactionTemplate.class, MeterBinder.class})
@ConditionalOnBean(value = JdbcTableNameResolver.class, name = {"outboxJdbcClient", "outboxTransactionTemplate"})
@EnableConfigurationProperties(OutboxRetentionProperties.class)
public class EagleOutboxAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public OutboxMaintenance outboxMaintenance(BeanFactory beans,
                                               JdbcTableNameResolver tables,
                                               OutboxRetentionProperties retention,
                                               ObjectProvider<Clock> clockProvider,
                                               ObjectProvider<DataSource> dataSourceProvider) {
        return new OutboxMaintenance(
                beans.getBean("outboxJdbcClient", JdbcClient.class),
                beans.getBean("outboxTransactionTemplate", TransactionTemplate.class),
                tables.getOutboxRecord(),
                retention,
                clockProvider.getIfAvailable(Clock::systemDefaultZone),
                OutboxMaintenance.detectDialect(dataSourceProvider.getIfUnique()));
    }
}
