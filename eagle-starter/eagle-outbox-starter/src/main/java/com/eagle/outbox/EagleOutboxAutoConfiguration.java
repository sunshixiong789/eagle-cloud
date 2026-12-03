package com.eagle.outbox;

import io.namastack.outbox.JdbcTableNameResolver;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;

@AutoConfiguration(afterName = "io.namastack.outbox.config.JdbcOutboxAutoConfiguration")
@ConditionalOnBean(value = JdbcTableNameResolver.class, name = {"outboxJdbcClient", "outboxTransactionTemplate"})
@EnableConfigurationProperties(OutboxRetentionProperties.class)
public class EagleOutboxAutoConfiguration {

    @Bean
    OutboxMaintenance outboxMaintenance(BeanFactory beans, JdbcTableNameResolver tables,
                                        OutboxRetentionProperties retention, Clock clock) {
        return new OutboxMaintenance(beans.getBean("outboxJdbcClient", JdbcClient.class),
                beans.getBean("outboxTransactionTemplate", TransactionTemplate.class),
                tables.getOutboxRecord(), retention, clock);
    }
}
