package com.eagle.system.message.announcement.infrastructure.cache;

import com.eagle.system.message.announcement.application.port.AnnouncementCachePort;
import com.eagle.system.message.announcement.domain.event.AnnouncementPublishedEvent;
import com.eagle.system.message.announcement.domain.event.AnnouncementRevokedEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * 公告缓存事务后失效监听器。
 *
 * <p>在公告发布或撤回的数据库事务提交后执行缓存失效，避免事务未提交前清缓存导致并发读回填脏数据。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AnnouncementCacheEvictionListener {

    private final AnnouncementCachePort announcementCache;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onAnnouncementPublished(AnnouncementPublishedEvent event) {
        evictSafely("published", event.getAnnouncementId());
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onAnnouncementRevoked(AnnouncementRevokedEvent event) {
        evictSafely("revoked", event.getAnnouncementId());
    }

    private void evictSafely(String action, @Nullable Long announcementId) {
        try {
            announcementCache.invalidateActiveCache();
        } catch (RuntimeException ex) {
            log.warn("announcement cache eviction failed after {}: id={}", action, announcementId, ex);
        }
    }
}
