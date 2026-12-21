package com.eagle.system.file.infrastructure.storage;

import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.system.file.domain.repository.PendingFileUploadRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;

/** 单独采集共享积压。采集失败保留上次成功值，通知失败不会占用文件恢复线程。 */
@Component
class FileRecoveryMetrics {
    private final PendingFileUploadRepository pending;
    private final Clock clock;
    private final Counter failures;
    private volatile Snapshot snapshot = new Snapshot(Double.NaN, Double.NaN, 0);

    FileRecoveryMetrics(PendingFileUploadRepository pending, Clock clock, MeterRegistry registry) {
        this.pending = pending;
        this.clock = clock;
        failures = registry.counter("eagle.file.recovery.sample.failures");
        Gauge.builder("eagle.file.recovery.last.success.seconds", this, m -> m.snapshot.lastSuccess()).register(registry);
        Gauge.builder("eagle.file.recovery.exhausted", this, m -> m.snapshot.count()).register(registry);
        Gauge.builder("eagle.file.recovery.oldest.seconds", this, m -> m.snapshot.age()).register(registry);
    }

    @Scheduled(scheduler = "recoveryMetricsScheduler", fixedDelayString = "${eagle.file.recovery-delay:PT1M}")
    void sample() {
        try {
            var now = LocalDateTime.now(clock);
            var stats = TenantContextHolder.runIgnoringTenant(() -> pending.exhausted(now));
            var oldest = stats.getOldest();
            snapshot = new Snapshot(stats.getTotal(),
                    oldest == null ? 0 : Math.max(0, Duration.between(oldest, now).toSeconds()),
                    clock.instant().getEpochSecond());
        } catch (RuntimeException ex) {
            failures.increment();
            throw ex;
        }
    }

    private record Snapshot(double count, double age, long lastSuccess) {}
}
