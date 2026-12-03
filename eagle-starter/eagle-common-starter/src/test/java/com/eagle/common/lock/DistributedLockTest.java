package com.eagle.common.lock;

import com.eagle.common.exception.ServiceException;
import com.eagle.common.exception.codes.CommonErrorCode;
import com.eagle.common.exception.codes.LockErrorCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link DistributedLock} 默认方法单元测试。
 */
@DisplayName("DistributedLock")
class DistributedLockTest {

    @Test
    @DisplayName("tryRunIfAbsent 获取锁成功时执行任务并返回 true")
    void tryRunIfAbsentExecutesAndReturnsTrueOnSuccess() {
        AtomicBoolean executed = new AtomicBoolean(false);
        DistributedLock lock = new DistributedLock() {
            @Override
            public <T> T tryLock(String lockKey, long waitTime, long leaseTime, Supplier<T> supplier) {
                assertThat(lockKey).isEqualTo("job:lock");
                assertThat(waitTime).isZero();
                assertThat(leaseTime).isEqualTo(120L);
                return supplier.get();
            }
        };

        boolean ran = lock.tryRunIfAbsent("job:lock", 120L, () -> executed.set(true));

        assertThat(ran).isTrue();
        assertThat(executed).isTrue();
    }

    @Test
    @DisplayName("tryRunIfAbsent 锁被其他实例占用（LOCK_ACQUIRE_FAILED）时返回 false")
    void tryRunIfAbsentReturnsFalseWhenLockHeld() {
        DistributedLock lock = new DistributedLock() {
            @Override
            public <T> T tryLock(String lockKey, long waitTime, long leaseTime, Supplier<T> supplier) {
                throw LockErrorCode.LOCK_ACQUIRE_FAILED.toServiceException();
            }
        };

        boolean ran = lock.tryRunIfAbsent("job:lock", 60L, () -> { });

        assertThat(ran).isFalse();
    }

    @Test
    @DisplayName("tryRunIfAbsent 遇到非抢锁失败的异常时原样向外抛出")
    void tryRunIfAbsentPropagatesOtherExceptions() {
        DistributedLock lock = new DistributedLock() {
            @Override
            public <T> T tryLock(String lockKey, long waitTime, long leaseTime, Supplier<T> supplier) {
                throw CommonErrorCode.INTERNAL_SERVER_ERROR.toServiceException();
            }
        };

        assertThatThrownBy(() -> lock.tryRunIfAbsent("job:lock", 60L, () -> { }))
                .isInstanceOf(ServiceException.class);
    }
}
