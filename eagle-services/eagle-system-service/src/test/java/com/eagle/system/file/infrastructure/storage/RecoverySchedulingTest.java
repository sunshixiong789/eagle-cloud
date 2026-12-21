package com.eagle.system.file.infrastructure.storage;

import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.system.file.application.service.FileApplicationService;
import com.eagle.system.file.domain.repository.PendingFileUploadRepository;
import com.eagle.system.message.announcement.application.service.AnnouncementAdminApplicationService;
import com.eagle.system.message.announcement.domain.repository.AnnouncementRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.FilterType;
import org.springframework.core.env.MapPropertySource;
import org.springframework.scheduling.annotation.EnableScheduling;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class RecoverySchedulingTest {
    @Test
    @DisplayName("采样首次失败保持未知，后续失败保留最近成功时间并计数，恢复后清零")
    void shouldTrackFreshnessWhenQueriesFail() {
        var repo = mock(PendingFileUploadRepository.class);
        var backlog = mock(PendingFileUploadRepository.Backlog.class);
        when(backlog.getTotal()).thenReturn(1L, 0L);
        when(repo.exhausted(any())).thenThrow(new IllegalStateException()).thenReturn(backlog)
                .thenThrow(new IllegalStateException()).thenReturn(backlog);
        var registry = new SimpleMeterRegistry();
        var metrics = new FileRecoveryMetrics(repo, Clock.fixed(Instant.ofEpochSecond(300), ZoneOffset.UTC), registry);
        var last = registry.get("eagle.file.recovery.last.success.seconds").gauge();
        var count = registry.get("eagle.file.recovery.exhausted").gauge();
        assertThatThrownBy(metrics::sample).isInstanceOf(IllegalStateException.class);
        assertThat(last.value()).isZero();
        assertThat(count.value()).isNaN();
        metrics.sample();
        assertThatThrownBy(metrics::sample).isInstanceOf(IllegalStateException.class);
        assertThat(count.value()).isOne();
        assertThat(last.value()).isEqualTo(300);
        assertThat(registry.get("eagle.file.recovery.sample.failures").counter().count()).isEqualTo(2);
        metrics.sample();
        assertThat(count.value()).isZero();
    }

    @Configuration(proxyBeanMethods = false)
    @EnableScheduling
    @ComponentScan(basePackages = "com.eagle.system", useDefaultFilters = false,
            includeFilters = @ComponentScan.Filter(type = FilterType.REGEX,
                    pattern = ".*\\.(IsolatedTaskConfiguration|FileUploadRecovery|FileRecoveryMetrics|AnnouncementPublicationJob)"))
    static class Jobs {}

    @Test
    @DisplayName("阻塞一租户整批上传期间，其他租户的短时预约与持续采样照常运行，释放后每项仅处理一次")
    void shouldMeetShortWindowWhenUploadsBlock() throws Exception {
        var pending = mock(PendingFileUploadRepository.class);
        var files = mock(FileApplicationService.class);
        var announcements = mock(AnnouncementRepository.class);
        var publisher = mock(AnnouncementAdminApplicationService.class);
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var done = new CountDownLatch(32);
        var sampled = new CountDownLatch(5);
        var sent = new CountDownLatch(1);
        var delivered = new AtomicBoolean();
        var dueAt = new AtomicLong(Long.MAX_VALUE);
        var skew = new AtomicLong();
        var last = new AtomicLong();
        var gap = new AtomicLong();
        var tasks = LongStream.range(1, 33).mapToObj(id -> {
            var item = mock(PendingFileUploadRepository.DueUpload.class);
            when(item.getTenantId()).thenReturn("busy");
            when(item.getFileId()).thenReturn(id);
            return item;
        }).toList();
        when(pending.findDue(any(), any())).thenReturn(tasks).thenReturn(List.of());
        doAnswer(i -> {
            if (started.getCount() > 0) {
                dueAt.set(System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(100));
                started.countDown();
            }
            release.await(7, TimeUnit.SECONDS);
            done.countDown();
            return null;
        }).when(files).retryUpload(any());
        var stats = mock(PendingFileUploadRepository.Backlog.class);
        when(pending.exhausted(any())).thenAnswer(i -> {
            if (started.getCount() == 0 && release.getCount() == 1) {
                long now = System.nanoTime();
                long before = last.getAndSet(now);
                if (before != 0) {
                    gap.accumulateAndGet(now - before, Math::max);
                }
                sampled.countDown();
            }
            return stats;
        });
        var item = mock(AnnouncementRepository.DuePublication.class);
        when(item.getTenantId()).thenReturn("healthy");
        when(item.getId()).thenReturn(1L);
        when(announcements.findDue(any(), anyLong(), any())).thenAnswer(i ->
                System.nanoTime() >= dueAt.get() && delivered.compareAndSet(false, true) ? List.of(item) : List.of());
        doAnswer(i -> {
            assertThat(TenantContextHolder.getTenantId()).isEqualTo("healthy");
            skew.set(System.nanoTime() - dueAt.get());
            sent.countDown();
            return null;
        }).when(publisher).activate(1L);
        try (var context = new AnnotationConfigApplicationContext()) {
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource(
                    "schedule", Map.of("eagle.file.recovery-delay", "PT0.1S")));
            context.registerBean(Clock.class, Clock::systemUTC);
            context.registerBean(SimpleMeterRegistry.class, () -> new SimpleMeterRegistry());
            context.registerBean(PendingFileUploadRepository.class, () -> pending);
            context.registerBean(FileApplicationService.class, () -> files);
            context.registerBean(AnnouncementRepository.class, () -> announcements);
            context.registerBean(AnnouncementAdminApplicationService.class, () -> publisher);
            context.register(Jobs.class);
            context.refresh();
            try {
                assertThat(started.await(3, TimeUnit.SECONDS)).isTrue();
                assertThat(sent.await(2, TimeUnit.SECONDS)).isTrue();
                assertThat(sampled.await(1, TimeUnit.SECONDS)).isTrue();
                assertThat(skew.get()).isLessThan(TimeUnit.SECONDS.toNanos(2));
                assertThat(gap.get()).isLessThan(TimeUnit.SECONDS.toNanos(1));
                verify(pending, times(1)).findDue(any(), any());
                System.out.printf("T11 skewMs=%d maxSampleGapMs=%d%n", skew.get()/1_000_000, gap.get()/1_000_000);
            } finally {
                release.countDown();
            }
            assertThat(done.await(3, TimeUnit.SECONDS)).isTrue();
            for (long id = 1; id <= 32; id++) {
                verify(files).retryUpload(id);
            }
            verify(publisher).activate(1L);
        }
    }
}
