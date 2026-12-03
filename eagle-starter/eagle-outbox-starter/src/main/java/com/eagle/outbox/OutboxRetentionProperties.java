package com.eagle.outbox;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

@ConfigurationProperties("eagle.outbox.retention")
public record OutboxRetentionProperties(@DefaultValue("7d") Duration completedAge,
                                        @DefaultValue("1000") int batchSize,
                                        @DefaultValue("1m") Duration interval) {

    public OutboxRetentionProperties {
        if (!completedAge.isPositive() || !interval.isPositive() || batchSize < 1) {
            throw new IllegalArgumentException("Outbox 成功记录保留期、清理间隔和批量必须大于零");
        }
    }
}
