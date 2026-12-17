package com.eagle.outbox;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/**
 * Outbox 成功记录保留与清理调度配置。
 *
 * @param completedAge 已完成记录保留时长（必须为正数，默认 7 天）
 * @param batchSize    单批认领与删除的最大记录数（必须大于等于 1，默认 1000）
 * @param mode MANAGED 由数据所有者执行归档，保留指标，停用直接清理
 * @param interval     清理任务执行间隔与初始延迟（必须为正数，默认 1 分钟）
 */
@ConfigurationProperties("eagle.outbox.retention")
public record OutboxRetentionProperties(@DefaultValue("7d") Duration completedAge,
                                        @DefaultValue("1000") int batchSize,
                                        @DefaultValue("1m") Duration interval,
                                        @DefaultValue("DIRECT") Mode mode) {

    public enum Mode { DIRECT, MANAGED }

    public OutboxRetentionProperties(Duration completedAge, int batchSize, Duration interval) {
        this(completedAge, batchSize, interval, Mode.DIRECT);
    }

    @org.springframework.boot.context.properties.bind.ConstructorBinding
    @SuppressWarnings("ConstantConditions")
    public OutboxRetentionProperties {
        if (completedAge == null || !completedAge.isPositive()
                || interval == null || !interval.isPositive()
                || batchSize < 1) {
            throw new IllegalArgumentException("Outbox 成功记录保留期、清理间隔和批量必须大于零");
        }
    }
}
