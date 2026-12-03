package com.eagle.auth.core.infrastructure.event;

import com.eagle.common.lock.DistributedLock;
import com.eagle.outbox.OutboxRetentionProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.modulith.events.CompletedEventPublications;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 内部事务监听器及切换前的外发记录共用 Modulith 发布登记表。 */
@Component
@ConditionalOnProperty(name = "namastack.outbox.enabled", matchIfMissing = true)
@RequiredArgsConstructor
class LocalPublicationRetention {

    static final String LOCK_KEY = "auth:local-publication:purge";
    static final long LOCK_LEASE_SECONDS = 120L;

    private final CompletedEventPublications completed;
    private final OutboxRetentionProperties retention;
    private final ObjectProvider<DistributedLock> distributedLockProvider;

    @Scheduled(fixedDelayString = "${eagle.outbox.retention.interval:PT1M}",
            initialDelayString = "${eagle.outbox.retention.interval:PT1M}")
    void purgeCompleted() {
        DistributedLock lock = distributedLockProvider.getIfAvailable();
        if (lock != null) {
            lock.tryRunIfAbsent(LOCK_KEY, LOCK_LEASE_SECONDS,
                    () -> completed.deletePublicationsOlderThan(retention.completedAge()));
        } else {
            completed.deletePublicationsOlderThan(retention.completedAge());
        }
    }
}
