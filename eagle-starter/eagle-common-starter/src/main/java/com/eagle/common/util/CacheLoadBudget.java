package com.eagle.common.util;

import com.eagle.common.exception.codes.CommonErrorCode;

import java.util.concurrent.Semaphore;
import java.util.function.Supplier;

/** 限制单实例、单缓存区域并发回源，满额快速失败，避免排队消耗数据库连接。 */
public final class CacheLoadBudget {

    private final Semaphore slots;

    public CacheLoadBudget(int permits) {
        if (permits < 1) {
            throw new IllegalArgumentException("回源并发数必须为正");
        }
        slots = new Semaphore(permits);
    }

    public <T> T load(Supplier<T> loader) {
        if (!slots.tryAcquire()) {
            throw CommonErrorCode.SERVICE_UNAVAILABLE.toServiceException();
        }
        try {
            return loader.get();
        } finally {
            slots.release();
        }
    }
}
