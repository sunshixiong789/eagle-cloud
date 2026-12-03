package com.eagle.system.log.infrastructure.schedule;

import com.eagle.common.exception.codes.LockErrorCode;
import com.eagle.common.lock.DistributedLock;
import com.eagle.system.log.domain.repository.LogRepository;
import com.eagle.system.log.infrastructure.config.LogCleanupProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.List;
import java.util.function.Supplier;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link LogCleanupTask} 单元测试。
 */
@DisplayName("LogCleanupTask")
class LogCleanupTaskTest {

    private LogRepository logRepository;
    private LogCleanupProperties properties;
    private TransactionTemplate transactionTemplate;

    @BeforeEach
    void setUp() {
        logRepository = mock(LogRepository.class);
        properties = new LogCleanupProperties();
        properties.setBatchSize(2);
        properties.setMaxBatches(5);
        properties.setRetentionDays(30);
        properties.setLockLeaseSeconds(120L);
        transactionTemplate = new TransactionTemplate() {
            @Override
            public <T> T execute(TransactionCallback<T> action) {
                return action.doInTransaction(mock(TransactionStatus.class));
            }
        };
    }

    private LogCleanupTask createTask(DistributedLock lock) {
        StaticListableBeanFactory bf = new StaticListableBeanFactory();
        if (lock != null) {
            bf.addBean("distributedLock", lock);
        }
        return new LogCleanupTask(
                logRepository,
                properties,
                transactionTemplate,
                bf.getBeanProvider(DistributedLock.class));
    }

    @Test
    @DisplayName("关闭清理开关时不抢锁也不查库")
    void skipsWhenDisabled() {
        properties.setEnabled(false);
        DistributedLock lock = mock(DistributedLock.class);
        LogCleanupTask task = createTask(lock);

        task.cleanupExpiredLogs();

        verify(lock, never()).tryRunIfAbsent(any(), any(Long.class), any());
        verify(logRepository, never()).findIdsByCreateTimeBefore(any(), any());
    }

    @Test
    @DisplayName("其他实例已持有分布式锁时跳过本轮清理")
    void skipsWhenLockAlreadyHeldByAnotherReplica() {
        DistributedLock lock = new DistributedLock() {
            @Override
            public <T> T tryLock(String lockKey, long waitTime, long leaseTime, Supplier<T> supplier) {
                throw LockErrorCode.LOCK_ACQUIRE_FAILED.toServiceException();
            }
        };
        LogCleanupTask task = createTask(lock);

        task.cleanupExpiredLogs();

        verify(logRepository, never()).findIdsByCreateTimeBefore(any(), any());
    }

    @Test
    @DisplayName("抢到分布式锁后按 batchSize 分批短事务删除并在不足一批时结束")
    void deletesInBatchesAndStopsWhenLastBatchSmaller() {
        when(logRepository.findIdsByCreateTimeBefore(any(LocalDateTime.class), eq(PageRequest.of(0, 2))))
                .thenReturn(List.of(1L, 2L))
                .thenReturn(List.of(3L));
        when(logRepository.deleteByIdIn(List.of(1L, 2L))).thenReturn(2);
        when(logRepository.deleteByIdIn(List.of(3L))).thenReturn(1);

        DistributedLock lock = new DistributedLock() {
            @Override
            public <T> T tryLock(String lockKey, long waitTime, long leaseTime, Supplier<T> supplier) {
                return supplier.get();
            }
        };
        LogCleanupTask task = createTask(lock);

        task.cleanupExpiredLogs();

        verify(logRepository, times(2)).findIdsByCreateTimeBefore(any(), eq(PageRequest.of(0, 2)));
        verify(logRepository).deleteByIdIn(List.of(1L, 2L));
        verify(logRepository).deleteByIdIn(List.of(3L));
    }

    @Test
    @DisplayName("达到 maxBatches 上限时安全停止，避免单次调度阻塞过久")
    void stopsAtMaxBatchesCap() {
        properties.setMaxBatches(2);
        when(logRepository.findIdsByCreateTimeBefore(any(LocalDateTime.class), eq(PageRequest.of(0, 2))))
                .thenReturn(List.of(10L, 11L));
        when(logRepository.deleteByIdIn(List.of(10L, 11L))).thenReturn(2);

        LogCleanupTask task = createTask(null);

        task.cleanupExpiredLogs();

        verify(logRepository, times(2)).findIdsByCreateTimeBefore(any(), eq(PageRequest.of(0, 2)));
        verify(logRepository, times(2)).deleteByIdIn(List.of(10L, 11L));
    }
}
