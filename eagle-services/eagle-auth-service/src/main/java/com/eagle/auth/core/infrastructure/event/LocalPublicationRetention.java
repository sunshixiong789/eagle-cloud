package com.eagle.auth.core.infrastructure.event;

import com.eagle.outbox.OutboxRetentionProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.modulith.events.CompletedEventPublications;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 内部事务监听器及切换前的外发记录共用 Modulith 发布登记表。 */
@Component
@ConditionalOnProperty(name = "namastack.outbox.enabled", matchIfMissing = true)
@RequiredArgsConstructor
class LocalPublicationRetention {

    private final CompletedEventPublications completed;
    private final OutboxRetentionProperties retention;

    @Scheduled(fixedDelayString = "${eagle.outbox.retention.interval:PT1M}",
            initialDelayString = "${eagle.outbox.retention.interval:PT1M}")
    void purgeCompleted() {
        completed.deletePublicationsOlderThan(retention.completedAge());
    }
}
