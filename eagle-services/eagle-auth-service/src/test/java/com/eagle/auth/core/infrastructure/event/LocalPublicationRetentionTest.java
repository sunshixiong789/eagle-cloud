package com.eagle.auth.core.infrastructure.event;

import com.eagle.common.exception.codes.LockErrorCode;
import com.eagle.common.lock.DistributedLock;
import com.eagle.outbox.OutboxRetentionProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.modulith.events.CompletedEventPublications;

import java.time.Duration;
import java.util.function.Supplier;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * {@link LocalPublicationRetention} 多实例并发清理保护测试。
 */
@DisplayName("LocalPublicationRetention")
class LocalPublicationRetentionTest {

    private final OutboxRetentionProperties retention = new OutboxRetentionProperties(
            Duration.ofDays(7), 200, Duration.ofMinutes(1));

    @Test
    @DisplayName("获取分布式锁成功时执行已完成发布记录清理")
    void executesCleanupWhenLockAcquired() {
        CompletedEventPublications completed = mock(CompletedEventPublications.class);
        DistributedLock lock = new DistributedLock() {
            @Override
            public <T> T tryLock(String lockKey, long waitTime, long leaseTime, Supplier<T> supplier) {
                return supplier.get();
            }
        };

        new LocalPublicationRetention(completed, retention, providerFor(lock)).purgeCompleted();

        verify(completed).deletePublicationsOlderThan(Duration.ofDays(7));
    }

    @Test
    @DisplayName("分布式锁被其他实例占用时静默跳过本轮清理")
    void skipsCleanupWhenLockHeld() {
        CompletedEventPublications completed = mock(CompletedEventPublications.class);
        DistributedLock lock = new DistributedLock() {
            @Override
            public <T> T tryLock(String lockKey, long waitTime, long leaseTime, Supplier<T> supplier) {
                throw LockErrorCode.LOCK_ACQUIRE_FAILED.toServiceException();
            }
        };

        new LocalPublicationRetention(completed, retention, providerFor(lock)).purgeCompleted();

        verify(completed, never()).deletePublicationsOlderThan(Duration.ofDays(7));
    }

    @Test
    @DisplayName("未配置 DistributedLock Bean 时回退直接清理")
    void fallsBackToDirectCleanupWhenNoLockBean() {
        CompletedEventPublications completed = mock(CompletedEventPublications.class);

        new LocalPublicationRetention(completed, retention, providerFor(null)).purgeCompleted();

        verify(completed).deletePublicationsOlderThan(Duration.ofDays(7));
    }

    private static ObjectProvider<DistributedLock> providerFor(DistributedLock lock) {
        StaticListableBeanFactory beanFactory = new StaticListableBeanFactory();
        if (lock != null) {
            beanFactory.addBean("distributedLock", lock);
        }
        return beanFactory.getBeanProvider(DistributedLock.class);
    }
}
