package com.eagle.system.log.infrastructure.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 审计日志清理配置属性
 * <p>
 * 对应 application.yml 中的 {@code eagle.log.cleanup} 前缀配置。
 *
 * @author sunshixiong
 */
@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "eagle.log.cleanup")
public class LogCleanupProperties {

    /**
     * 是否启用自动清理
     */
    private boolean enabled = true;

    /**
     * 日志保留天数（超过此天数的日志将被删除）
     */
    private int retentionDays = 90;

    /**
     * cron 表达式（默认每天凌晨 2 点执行）
     */
    private String cron = "0 0 2 * * ?";

    /**
     * 单批删除的最大记录数，避免单事务长锁全表扫描
     */
    private int batchSize = 1000;

    /**
     * 单次调度允许执行的最大批次数，防止积压数据一次清理阻塞过久
     */
    private int maxBatches = 500;

    /**
     * 多实例并发防重分布式锁租约时长（秒）
     */
    private long lockLeaseSeconds = 300L;
}
