package com.eagle.redis.lock;

import com.eagle.common.exception.ServiceException;
import com.eagle.common.exception.codes.LockErrorCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link RedisDistributedLock} 单元测试。
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("RedisDistributedLock 分布式锁")
class RedisDistributedLockTest {

    @Mock
    private RedissonClient redissonClient;

    @Mock
    private RLock rLock;

    private RedisDistributedLock distributedLock;

    @BeforeEach
    void setUp() {
        distributedLock = new RedisDistributedLock(redissonClient);
        when(redissonClient.getLock("lock:order:1")).thenReturn(rLock);
    }

    @Test
    @DisplayName("抢锁成功执行业务并在持有锁时解锁")
    void shouldExecuteAndUnlockWhenAcquired() throws InterruptedException {
        when(rLock.tryLock(5L, 30L, TimeUnit.SECONDS)).thenReturn(true);
        when(rLock.isHeldByCurrentThread()).thenReturn(true);

        String result = distributedLock.tryLock("order:1", 5L, 30L, () -> "done");

        assertThat(result).isEqualTo("done");
        verify(rLock).unlock();
    }

    @Test
    @DisplayName("抢锁失败抛 LOCK_ACQUIRE_FAILED，不执行 unlock")
    void shouldThrowServiceExceptionWhenAcquireFailed() throws InterruptedException {
        when(rLock.tryLock(3L, 30L, TimeUnit.SECONDS)).thenReturn(false);

        assertThatThrownBy(() -> distributedLock.tryLock("order:1", () -> "never"))
                .isInstanceOf(ServiceException.class)
                .extracting(ex -> ((ServiceException) ex).getErrorCode())
                .isEqualTo(LockErrorCode.LOCK_ACQUIRE_FAILED);

        verify(rLock, never()).unlock();
    }

    @Test
    @DisplayName("抢锁中断时恢复线程中断标记并抛 LOCK_INTERRUPTED")
    void shouldRestoreInterruptFlagAndThrowWhenInterrupted() throws InterruptedException {
        when(rLock.tryLock(1L, 10L, TimeUnit.SECONDS)).thenThrow(new InterruptedException("interrupted"));

        try {
            assertThatThrownBy(() -> distributedLock.tryLock("order:1", 1L, 10L, () -> {
            }))
                    .isInstanceOf(ServiceException.class)
                    .extracting(ex -> ((ServiceException) ex).getErrorCode())
                    .isEqualTo(LockErrorCode.LOCK_INTERRUPTED);
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
        verify(rLock, never()).unlock();
    }

    @Test
    @DisplayName("tryRunIfAbsent 在锁被占用时返回 false，成功抢占时执行任务并返回 true")
    void shouldHandleTryRunIfAbsent() throws InterruptedException {
        when(rLock.tryLock(0L, 15L, TimeUnit.SECONDS)).thenReturn(false, true);
        when(rLock.isHeldByCurrentThread()).thenReturn(true);

        AtomicBoolean ran = new AtomicBoolean(false);
        assertThat(distributedLock.tryRunIfAbsent("order:1", 15L, () -> ran.set(true))).isFalse();
        assertThat(ran).isFalse();

        assertThat(distributedLock.tryRunIfAbsent("order:1", 15L, () -> ran.set(true))).isTrue();
        assertThat(ran).isTrue();
        verify(rLock).unlock();
    }
}
