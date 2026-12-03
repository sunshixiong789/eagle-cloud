package com.eagle.outbox;

import io.namastack.outbox.JdbcTableNameResolver;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.simple.JdbcClient;

@AutoConfiguration(afterName = "io.namastack.outbox.config.JdbcOutboxAutoConfiguration")
@ConditionalOnBean(JdbcTableNameResolver.class)
@EnableConfigurationProperties(OutboxRetentionProperties.class)
public class EagleOutboxAutoConfiguration {

    @Bean
    OutboxMaintenance outboxMaintenance(JdbcClient jdbc, JdbcTableNameResolver tables,
                                        OutboxRetentionProperties retention) {
        return new OutboxMaintenance(jdbc, tables.getOutboxRecord(), retention);
    }
}
