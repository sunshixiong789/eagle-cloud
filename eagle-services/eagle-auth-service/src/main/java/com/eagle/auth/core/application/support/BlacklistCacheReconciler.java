package com.eagle.auth.core.application.support;

import com.eagle.auth.core.domain.model.enums.BlacklistType;
import com.eagle.auth.core.domain.port.BlacklistCacheStore;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.concurrent.Executor;
import java.util.concurrent.Semaphore;

/** 仅做缓存差异修复。名额用尽时跳过，不让注册事务排队等待 Redis。 */
@Component
public class BlacklistCacheReconciler {
    private static final int LIMIT = 4;
    private final Semaphore slots = new Semaphore(LIMIT);
    private final BlacklistCacheStore store;
    private final Executor executor;
    private final Counter skipped;
    private final Counter failed;

    @Autowired
    public BlacklistCacheReconciler(BlacklistCacheStore store, MeterRegistry registry) {
        this(store, registry, Thread::startVirtualThread);
    }

    public BlacklistCacheReconciler(BlacklistCacheStore store, MeterRegistry registry, Executor executor) {
        this.store = store;
        this.executor = executor;
        skipped = registry.counter("eagle.blacklist.repair.skipped");
        failed = registry.counter("eagle.blacklist.repair.failures");
        Gauge.builder("eagle.blacklist.repair.active", slots, s -> LIMIT - s.availablePermits()).register(registry);
    }

    public void reconcile(BlacklistType type, String value, boolean active) {
        if (!slots.tryAcquire()) {
            skipped.increment();
            return;
        }
        try {
            executor.execute(() -> {
                try {
                    var cached = store.membership(type, value);
                    if (cached == BlacklistCacheStore.Membership.UNKNOWN) {
                        failed.increment();
                    } else if (active && cached == BlacklistCacheStore.Membership.ABSENT) {
                        store.add(type, value);
                    } else if (!active && cached == BlacklistCacheStore.Membership.PRESENT) {
                        store.remove(type, value);
                    }
                } catch (RuntimeException ex) {
                    failed.increment();
                } finally {
                    slots.release();
                }
            });
        } catch (RuntimeException ex) {
            slots.release();
            failed.increment();
        }
    }
}
