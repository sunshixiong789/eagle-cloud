package com.eagle.system.log.infrastructure.schedule;

import com.eagle.common.lock.DistributedLock;
import com.eagle.system.log.domain.repository.LogRepository;
import com.eagle.system.log.infrastructure.config.LogCleanupProperties;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 审计日志定期清理任务（支持多实例分布式锁防重 + 分批短事务删除）。
 *
 * @author sunshixiong
 */
@Component
@RequiredArgsConstructor
public class LogCleanupTask {

    static final String LOCK_KEY = "system:schedule:log-cleanup";

    private static final Logger log = LoggerFactory.getLogger(LogCleanupTask.class);

    private final LogRepository logRepository;
    private final LogCleanupProperties properties;
    private final TransactionTemplate transactionTemplate;
    private final ObjectProvider<DistributedLock> distributedLockProvider;

    /**
     * 定期清理过期审计日志。
     */
    @Scheduled(cron = "${eagle.log.cleanup.cron:0 0 2 * * ?}")
    public void cleanupExpiredLogs() {
        if (!properties.isEnabled()) {
            return;
        }
        DistributedLock distributedLock = distributedLockProvider.getIfAvailable();
        if (distributedLock == null) {
            log.warn("DistributedLock bean unavailable, running log cleanup without cluster lock");
            executeBatchedCleanup();
            return;
        }
        boolean acquired = distributedLock.tryRunIfAbsent(
                LOCK_KEY,
                Math.max(1L, properties.getLockLeaseSeconds()),
                this::executeBatchedCleanup);
        if (!acquired) {
            log.info("审计日志清理任务已被其他实例抢占锁跳过, lockKey={}", LOCK_KEY);
        }
    }

    void executeBatchedCleanup() {
        LocalDateTime cutoff = LocalDateTime.now().minusDays(properties.getRetentionDays());
        int batchSize = Math.max(1, properties.getBatchSize());
        int maxBatches = Math.max(1, properties.getMaxBatches());

        int totalDeleted = 0;
        int batches = 0;
        for (int i = 0; i < maxBatches; i++) {
            Integer deletedInBatch = transactionTemplate.execute(status -> {
                List<Long> ids = logRepository.findIdsByCreateTimeBefore(cutoff, PageRequest.of(0, batchSize));
                if (ids.isEmpty()) {
                    return 0;
                }
                return logRepository.deleteByIdIn(ids);
            });
            int deleted = deletedInBatch != null ? deletedInBatch : 0;
            if (deleted == 0) {
                break;
            }
            totalDeleted += deleted;
            batches++;
            if (deleted < batchSize) {
                break;
            }
        }

        if (totalDeleted > 0) {
            log.info("审计日志清理完成, 删除 {} 天前的日志 {} 条（共 {} 批）",
                    properties.getRetentionDays(), totalDeleted, batches);
        }
    }
}
