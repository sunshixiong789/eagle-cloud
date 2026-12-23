package com.eagle.system.file.infrastructure.storage;

import com.eagle.resource.server.util.SecurityUtils;
import com.eagle.system.file.interfaces.controller.FileController;
import com.eagle.system.file.domain.port.FileWriteGuard;
import com.eagle.system.file.domain.port.FileScopePort;
import com.eagle.common.exception.NotFoundException;
import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.common.tenant.TenantProperties;
import com.eagle.common.tenant.TenantRuntime;
import com.eagle.datajpa.config.JpaConfig;
import com.eagle.system.file.application.service.FileApplicationService;
import com.eagle.system.file.application.support.FileUploadTransactions;
import com.eagle.system.file.config.FileStorageProperties;
import com.eagle.system.file.domain.model.FileMetadata;
import com.eagle.system.file.domain.model.PendingFileUpload;
import com.eagle.system.file.domain.model.enums.FileErrorCode;
import com.eagle.system.file.domain.port.FileStoragePort;
import com.eagle.system.file.domain.repository.FileMetadataRepository;
import com.eagle.system.file.domain.repository.PendingFileUploadRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.data.jpa.autoconfigure.DataJpaRepositoriesAutoConfiguration;
import org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.transaction.autoconfigure.TransactionAutoConfiguration;
import org.springframework.boot.transaction.autoconfigure.TransactionManagerCustomizationAutoConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.InputStream;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.LocalDateTime;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import static com.eagle.system.file.domain.port.FileWriteGuard.State.*;
import java.util.Random;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@SpringBootTest(classes = FileUploadRecoveryTest.TestApp.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
                "spring.datasource.url=jdbc:h2:mem:file_recovery;MODE=PostgreSQL",
                "spring.datasource.driver-class-name=org.h2.Driver",
                "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
                "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect",
                "spring.jpa.hibernate.ddl-auto=create-drop", "spring.flyway.enabled=false"
        })
class FileUploadRecoveryTest {

    @Autowired FileUploadTransactions uploads;
    @Autowired FileUploadRecovery recovery;
    @Autowired FileMetadataRepository files;
    @Autowired PendingFileUploadRepository pending;
    @Autowired TransactionTemplate transaction;
    @MockitoBean FileStoragePort storage;
    @MockitoBean FileWriteGuard writes;

    @org.junit.jupiter.api.BeforeEach
    void enableTenant() {
        when(writes.lockAndCheck()).thenReturn(WRITABLE);
        when(writes.lockForReservation()).thenAnswer(invocation -> TenantContextHolder.getTenantId());
        when(scopes.current()).thenAnswer(call ->
                new FileScopePort.Scope(TenantContextHolder.getTenantId(), true, java.util.Set.of()));
    }

    @Test
    @DisplayName("自定义范围不含本人时拒绝首次、无键和同键上传，暂存与额度均不变")
    void shouldRejectBeforeReservationWhenUploaderIsOutOfScope() {
        var properties = new TenantProperties();
        properties.setEnabled(true);
        TenantRuntime.configureForTest(properties);
        var body = new org.springframework.mock.web.MockMultipartFile("file", "x.txt", "text/plain", new byte[]{1});
        try (var security = org.mockito.Mockito.mockStatic(SecurityUtils.class)) {
            security.when(SecurityUtils::getCurrentUserId).thenReturn(42L);
            TenantContextHolder.runAsTenant("custom", () -> {
                when(scopes.current()).thenReturn(new FileScopePort.Scope("custom", false, java.util.Set.of("99")));
                for (String key : new String[]{null, "same", "same"}) {
                    assertThatThrownBy(() -> service.upload(body, key))
                            .isInstanceOf(com.eagle.common.exception.ForbiddenException.class);
                }
                assertThat(files.reservedBytes("custom")).isZero();
                assertThat(files.count()).isZero();
                assertThat(pending.count()).isZero();
                org.mockito.Mockito.verifyNoInteractions(storage);
            });
        } finally {
            TenantRuntime.reset();
        }
    }

    @Test
    @DisplayName("对象写入后租户冻结时返回原文件的 202，保持隐藏且不重复计费")
    void shouldReturnPendingReceiptWhenTenantFreezesDuringStorage() {
        var properties = new TenantProperties();
        properties.setEnabled(true);
        TenantRuntime.configureForTest(properties);
        var controller = new FileController(service);
        var file = new org.springframework.mock.web.MockMultipartFile("file", "x.txt", "text/plain", new byte[]{1});
        try (var security = org.mockito.Mockito.mockStatic(SecurityUtils.class)) {
            security.when(SecurityUtils::getCurrentUserId).thenReturn(42L);
            TenantContextHolder.runAsTenant("receipt", () -> {
                when(writes.lockAndCheck()).thenReturn(PAUSED);
                var result = controller.upload(file, "frozen");
                assertThat(result.getStatusCode().value()).isEqualTo(202);
                Long id = result.getBody().id();
                assertThat(result.getHeaders().getLocation()).hasToString("files/" + id + "/info");
                assertThat(result.getHeaders().getFirst("Retry-After")).isEqualTo("300");
                assertThat(files.findByIdAndDeletedFalse(id)).isEmpty();
                when(writes.lockAndCheck()).thenReturn(WRITABLE);
                assertThat(controller.upload(file, "frozen").getBody().id()).isEqualTo(id);
                assertThat(files.reservedBytes("receipt")).isEqualTo(1);
                transaction.executeWithoutResult(tx -> pending.findByFileId(id).orElseThrow()
                        .pauseUntil(LocalDateTime.now().minusMinutes(1)));
                service.retryUpload(id);
                service.retryUpload(id);
                assertThat(controller.upload(file, "frozen").getStatusCode().value()).isEqualTo(201);
                assertThat(files.findByIdAndDeletedFalse(id)).isPresent();
                assertThat(files.reservedBytes("receipt")).isEqualTo(1);
                verify(storage, times(2)).upload(any(), any(), any(), eq(1L), any());
                transaction.executeWithoutResult(tx -> files.findById(id).orElseThrow().markDeleted());
            });
        }
    }

    @Test
    @DisplayName("预留后冻结使发布暂停，后台延后但不扣次数，解冻后仅发布一次")
    void shouldKeepPendingWhenFrozenBeforePublication() {
        TenantContextHolder.runAsTenant("freeze", () -> {
            var metadata = FileMetadata.pendingUpload("bucket", "freeze/file", "f.txt", 1L, "text/plain", "42");
            Long id = uploads.reserve(metadata, new byte[]{1}).getId();
            when(writes.lockAndCheck()).thenReturn(PAUSED);
            assertThat(uploads.publish(id)).isEmpty();
            transaction.executeWithoutResult(tx -> pending.findByFileId(id).orElseThrow()
                    .pauseUntil(LocalDateTime.now().minusMinutes(1)));
            when(writes.lockAndCheck()).thenReturn(PAUSED, WRITABLE);
            assertThat(uploads.claim(id)).isEmpty();
            assertThat(files.findByIdAndDeletedFalse(id)).isEmpty();
            transaction.executeWithoutResult(tx -> {
                var task = pending.findByFileId(id).orElseThrow();
                assertThat(task.getRecoveryAttempts()).isZero();
                assertThat(task.getRetryAt()).isAfter(LocalDateTime.now());
                task.pauseUntil(LocalDateTime.now().minusMinutes(1));
            });
            assertThat(uploads.claim(id)).isPresent();
            assertThat(uploads.publish(id).orElseThrow().isDeleted()).isFalse();
            assertThat(uploads.claim(id)).isEmpty();
            transaction.executeWithoutResult(tx -> files.findById(id).orElseThrow().markDeleted());
        });
    }
    @Test
    @DisplayName("申请关闭延后，撤销后发布一次，永久关闭跨重启保留且不阻塞其他租户")
    void shouldRetainWithoutScanningWhenClosureIsFinal() {
        var properties = new TenantProperties();
        properties.setEnabled(true);
        TenantRuntime.configureForTest(properties);
        var ids = new java.util.HashMap<String, Long>();
        for (String tenant : java.util.List.of("closing", "cancelled", "healthy")) {
            TenantContextHolder.runAsTenant(tenant, () -> {
                var f = FileMetadata.pendingUpload("bucket", tenant, "a.txt", 1L, "text/plain", "42");
                var id = uploads.reserve(f, new byte[]{7}).getId();
                ids.put(tenant, id);
            });
        }
        var state = new java.util.HashMap<>(java.util.Map.of("closing", PAUSED, "cancelled", PAUSED, "healthy", WRITABLE));
        when(writes.lockAndCheck()).thenAnswer(call -> state.get(TenantContextHolder.getTenantId()));
        clock.days = 1;
        var worker = new FileUploadRecovery(pending, service, clock);
        worker.retryPendingUploads();
        verify(storage).upload(eq("bucket"), eq("healthy"), any(), eq(1L), any());
        state.put("cancelled", WRITABLE);
        state.put("closing", CLOSED);
        clock.days = 8;
        for (String tenant : java.util.List.of("closing", "cancelled")) {
            TenantContextHolder.runAsTenant(tenant, () -> transaction.executeWithoutResult(tx -> {
                var task = pending.findByFileId(ids.get(tenant)).orElseThrow();
                assertThat(task.getRecoveryAttempts()).isZero();
            }));
        }
        worker.retryPendingUploads();
        var restarted = new FileUploadRecovery(pending, service, clock);
        restarted.retryPendingUploads();
        restarted.retryPendingUploads();
        verify(storage).upload(eq("bucket"), eq("cancelled"), any(), eq(1L), any());
        verify(storage, org.mockito.Mockito.never()).upload(eq("bucket"), eq("closing"), any(), any(Long.class), any());
        TenantContextHolder.runAsTenant("closing", () -> transaction.executeWithoutResult(tx -> {
            var task = pending.findByFileId(ids.get("closing")).orElseThrow();
            assertThat(task.getRetainedAt()).isNotNull();
            assertThat(task.getPayload()).containsExactly(7);
            assertThat(task.getRecoveryAttempts()).isZero();
            assertThat(files.reservedBytes("closing")).isOne();
            assertThat(files.findByIdAndDeletedFalse(task.getFileId())).isEmpty();
            assertThat(pending.findDue(LocalDateTime.now(clock), org.springframework.data.domain.PageRequest.of(0, 32)))
                    .extracting(PendingFileUploadRepository.DueUpload::getFileId).doesNotContain(task.getFileId());
        }));
    }

    @Test
    @DisplayName("对象写入与发布间永久关闭时保留载荷，滞后的暂停和认领均不可重新发布")
    void shouldRetainOnceWhenClosedDuringStorage() {
        TenantContextHolder.runAsTenant("close-race", () -> {
            var file = FileMetadata.pendingUpload("bucket", "race-close", "a.txt", 1L, "text/plain", "42");
            var id = uploads.reserve(file, new byte[]{8}).getId();
            when(writes.lockAndCheck()).thenReturn(PAUSED, CLOSED, CLOSED, PAUSED, WRITABLE);
            assertThat(uploads.claim(id)).isEmpty();
            assertThat(uploads.publish(id)).isEmpty();
            clock.days = 9;
            assertThat(uploads.publish(id)).isEmpty();
            assertThat(uploads.claim(id)).isEmpty();
            assertThat(uploads.claim(id)).isEmpty();
            transaction.executeWithoutResult(tx -> {
                var task = pending.findByFileId(id).orElseThrow();
                assertThat(task.getRetainedAt()).isBefore(LocalDateTime.now(clock).minusDays(8));
                assertThat(task.getPayload()).containsExactly(8);
            });
        });
    }

    @MockitoBean FileScopePort scopes;

    @AfterEach
    void clearTenant() {
        clock.days = 0;
        TenantContextHolder.clear();
        TenantRuntime.reset();
    }

    @Test
    @DisplayName("发布事务回滚后文件保持隐藏，恢复任务按原租户、内容和键重放")
    void shouldRecoverSameObjectWhenPublicationRollsBack() {
        var properties = new TenantProperties();
        properties.setEnabled(true);
        TenantRuntime.configureForTest(properties);
        byte[] bytes = new byte[8192];
        new Random(1).nextBytes(bytes);
        String key = "acme/42/object.pdf";
        Long id = TenantContextHolder.runAsTenant("acme", () -> {
            var file = FileMetadata.pendingUpload("bucket", key, "report.pdf", bytes.length, "application/pdf", "42");
            return uploads.reserve(file, bytes).getId();
        });
        TenantContextHolder.runAsTenant("elsewhere", () -> {
            assertThatThrownBy(() -> uploads.publish(id)).isInstanceOf(NotFoundException.class);
            assertThat(uploads.claim(id)).isEmpty();
        });
        TenantContextHolder.runAsTenant("acme", () -> {
            transaction.executeWithoutResult(tx -> {
                assertThat(uploads.publish(id).orElseThrow().isDeleted()).isFalse();
                tx.setRollbackOnly();
            });
            assertThat(files.findByIdAndDeletedFalse(id)).isEmpty();
            assertThat(files.findUploadStatus(id, "42")).isPresent();
            assertThat(files.findUploadStatus(id, "other")).isEmpty();
            transaction.executeWithoutResult(tx -> pending.findByFileId(id).orElseThrow()
                    .deferRetryUntil(LocalDateTime.now().minusMinutes(1)));
        });

        when(storage.upload(eq("bucket"), eq(key), any(), eq((long) bytes.length), eq("application/pdf")))
                .thenThrow(FileErrorCode.FILE_UPLOAD_FAILED.toServiceException())
                .thenAnswer(call -> {
                    assertThat(TenantContextHolder.getTenantId()).isEqualTo("acme");
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
                    assertThat(call.<InputStream>getArgument(2).readAllBytes()).containsExactly(bytes);
                    return "stored";
                });
        recovery.retryPendingUploads();
        TenantContextHolder.runAsTenant("acme", () -> {
            assertThat(files.findByIdAndDeletedFalse(id)).isEmpty();
            assertThat(uploads.claim(id)).isEmpty();
            transaction.executeWithoutResult(tx -> pending.findByFileId(id).orElseThrow()
                    .deferRetryUntil(LocalDateTime.now().minusMinutes(1)));
        });
        recovery.retryPendingUploads();
        recovery.retryPendingUploads();
        verify(storage, times(2)).upload(eq("bucket"), eq(key), any(), eq((long) bytes.length), eq("application/pdf"));
        TenantContextHolder.runAsTenant("acme", () -> {
            assertThat(files.findByIdAndDeletedFalse(id)).isPresent();
            assertThat(pending.count()).isZero();
            assertThat(uploads.publish(id).orElseThrow().getId()).isEqualTo(id);
            transaction.executeWithoutResult(tx -> files.findById(id).orElseThrow().markDeleted());
            assertThatThrownBy(() -> uploads.publish(id)).isInstanceOf(NotFoundException.class);
        });
    }

    @Test
    @DisplayName("两个恢复工作线程同时认领到期任务，仅一个持有租约")
    void shouldGrantOneLeaseWhenTwoWorkersCompete() throws Exception {
        var properties = new TenantProperties();
        properties.setEnabled(true);
        TenantRuntime.configureForTest(properties);
        Long id = TenantContextHolder.runAsTenant("race", () -> {
            var file = FileMetadata.pendingUpload("bucket", "race/report.pdf", "report.pdf", 1, "application/pdf", "42");
            Long saved = uploads.reserve(file, new byte[] {1}).getId();
            transaction.executeWithoutResult(tx -> pending.findByFileId(saved).orElseThrow()
                    .deferRetryUntil(LocalDateTime.now().minusMinutes(1)));
            return saved;
        });
        var gate = new CyclicBarrier(2);
        Callable<Boolean> worker = () -> {
            gate.await(5, TimeUnit.SECONDS);
            return TenantContextHolder.runAsTenant("race", () -> uploads.claim(id).isPresent());
        };
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = workers.submit(worker);
            var second = workers.submit(worker);
            assertThat(first.get(10, TimeUnit.SECONDS)).isNotEqualTo(second.get(10, TimeUnit.SECONDS));
        } finally {
            TenantContextHolder.runAsTenant("race", () -> {
                uploads.publish(id);
            });
        }
    }

    @SpringBootConfiguration(proxyBeanMethods = false)
    @ImportAutoConfiguration({DataSourceAutoConfiguration.class, HibernateJpaAutoConfiguration.class,
            DataJpaRepositoriesAutoConfiguration.class, TransactionManagerCustomizationAutoConfiguration.class,
            TransactionAutoConfiguration.class, JpaConfig.class})
    @EntityScan(basePackageClasses = {FileMetadata.class, PendingFileUpload.class})
    @EnableJpaRepositories(basePackageClasses = FileMetadataRepository.class)
    @Import({FileApplicationService.class, FileUploadTransactions.class, FileStorageProperties.class,
            FileUploadRecovery.class, FileRecoveryMetrics.class, SimpleMeterRegistry.class})
    static class TestApp {
        @org.springframework.context.annotation.Bean
        TestClock clock() {
            return new TestClock();
        }
    }

    static class TestClock extends Clock {
        long days;

        @Override
        public Instant instant() {
            return Instant.now().plus(java.time.Duration.ofDays(days));
        }

        @Override
        public ZoneId getZone() {
            return ZoneId.systemDefault();
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return Clock.offset(Clock.system(zone), java.time.Duration.ofDays(days));
        }
    }

    @Autowired TestClock clock;
    @Autowired SimpleMeterRegistry meters;
    @Autowired FileRecoveryMetrics metrics;

    @Autowired FileApplicationService service;
    @Autowired javax.sql.DataSource dataSource;

    @Test
    @DisplayName("授权完成后才打开对象流，外层事务也被挂起，下载关闭时释放对象流")
    void shouldOpenOutsideTransactionWhenCallerHasTransaction() throws Exception {
        var properties = new TenantProperties();
        properties.setEnabled(true);
        TenantRuntime.configureForTest(properties);
        InputStream input = org.mockito.Mockito.mock(InputStream.class);
        when(storage.download("bucket", "slow")).thenAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            return input;
        });
        TenantContextHolder.runAsTenant("slow", () -> {
            var file = FileMetadata.create("bucket", "slow", "x.txt", 1L, "text/plain", null, "42");
            Long id = files.save(file).getId();
            when(scopes.current()).thenReturn(new FileScopePort.Scope("slow", true, java.util.Set.of()));
            transaction.executeWithoutResult(tx -> assertThat(service.download(id).input()).isSameAs(input));
            when(scopes.current()).thenReturn(new FileScopePort.Scope("slow", false, java.util.Set.of()));
            assertThatThrownBy(() -> service.download(id)).isInstanceOf(NotFoundException.class);
            verify(storage).download("bucket", "slow");
        });
        input.close();
        verify(input).close();
    }

    @Test
    @DisplayName("相同请求不重复计量，最后一次租约到期才转人工，删除后不得重新创建")
    void shouldStopPollingWhenLastLeaseExpires() {
        var properties = new TenantProperties();
        properties.setEnabled(true);
        TenantRuntime.configureForTest(properties);
        TenantContextHolder.runAsTenant("exhaust", () -> {
            var file = FileMetadata.pendingUpload("bucket", "once", "x.txt", 1L, "text/plain", "42");
            Long id = uploads.reserveOnce(file, new byte[]{1}, "key", "digest").file().getId();
            assertThat(uploads.reserveOnce(file, new byte[]{1}, "key", "digest").created()).isFalse();
            assertThatThrownBy(() -> uploads.reserveOnce(file, new byte[]{2}, "key", "other"))
                    .isInstanceOf(com.eagle.common.exception.ConflictException.class);
            assertThat(files.reservedBytes("exhaust")).isOne();
            transaction.executeWithoutResult(tx -> {
                var task = pending.findByFileId(id).orElseThrow();
                for (int i = 0; i < PendingFileUpload.MAX_RECOVERY_ATTEMPTS; i++) {
                    task.deferRetryUntil(LocalDateTime.now().plusMinutes(1));
                }
            });
            uploads.checkRecovery(id);
            transaction.executeWithoutResult(tx -> pending.findByFileId(id).orElseThrow()
                    .pauseUntil(LocalDateTime.now().minusMinutes(1)));
            assertThatThrownBy(() -> uploads.checkRecovery(id)).isInstanceOf(com.eagle.common.exception.ConflictException.class);
            assertThat(uploads.claim(id)).isEmpty();
            metrics.sample();
            assertThat(meters.get("eagle.file.recovery.exhausted").gauge().value()).isEqualTo(1);
            assertThat(meters.get("eagle.file.recovery.oldest.seconds").gauge().value()).isGreaterThanOrEqualTo(0);
            var next = new SimpleMeterRegistry();
            new FileRecoveryMetrics(pending, clock, next).sample();
            assertThat(next.get("eagle.file.recovery.exhausted").gauge().value()).isEqualTo(1);
            when(scopes.current()).thenReturn(new FileScopePort.Scope("exhaust", true, java.util.Set.of()));
            try (var user = org.mockito.Mockito.mockStatic(com.eagle.resource.server.util.SecurityUtils.class)) {
                user.when(com.eagle.resource.server.util.SecurityUtils::getCurrentUserId).thenReturn(42L);
                var api = new com.eagle.system.file.interfaces.controller.FileController(service);
                assertThatThrownBy(() -> api.info(id)).isInstanceOf(com.eagle.common.exception.ConflictException.class)
                        .extracting(e -> ((com.eagle.common.exception.ConflictException) e).getErrorCode())
                        .isEqualTo(FileErrorCode.RECOVERY_EXHAUSTED);
            }
            recovery.retryPendingUploads();
            recovery.retryPendingUploads();
            // H2 仅模拟已批准的工单复位，PostgreSQL 函数的权限和去重由 recovery.py 实测。
            new org.springframework.jdbc.core.JdbcTemplate(dataSource).update(
                    "update sys_pending_file_upload set recovery_attempts=0 where file_id=?", id);
            when(storage.upload(eq("bucket"), eq("once"), any(), eq(1L), eq("text/plain"))).thenReturn("ok");
            recovery.retryPendingUploads();
            recovery.retryPendingUploads();
            verify(storage).upload(eq("bucket"), eq("once"), any(), eq(1L), eq("text/plain"));
            assertThat(files.findByIdAndDeletedFalse(id)).isPresent();
            metrics.sample();
            assertThat(meters.get("eagle.file.recovery.exhausted").gauge().value()).isZero();
            assertThat(meters.get("eagle.file.recovery.oldest.seconds").gauge().value()).isZero();
            transaction.executeWithoutResult(tx -> files.findById(id).orElseThrow().markDeleted());
            assertThat(files.reservedBytes("exhaust")).isZero();
            assertThatThrownBy(() -> uploads.reserveOnce(file, new byte[]{1}, "key", "digest"))
                    .isInstanceOf(com.eagle.common.exception.ConflictException.class);
        });
    }

    @Test
    @DisplayName("单租户积压超过一页仍为其他租户保留恢复机会")
    void shouldInterleaveTenantsWhenBacklogExceedsPage() {
        var properties = new TenantProperties();
        properties.setEnabled(true);
        TenantRuntime.configureForTest(properties);
        var due = LocalDateTime.now().minusDays(1);
        for (String tenant : java.util.List.of("noisy", "quiet")) {
            TenantContextHolder.runAsTenant(tenant, () -> {
                for (int i = 0; i < ("noisy".equals(tenant) ? 4 : 1); i++) {
                    var file = FileMetadata.pendingUpload("bucket", tenant + i, "x.txt", 1L, "text/plain", "42");
                    Long id = uploads.reserve(file, new byte[]{1}).getId();
                    transaction.executeWithoutResult(tx -> pending.findByFileId(id).orElseThrow()
                            .pauseUntil("noisy".equals(tenant) ? due.minusMinutes(2) : due));
                }
            });
        }
        var page = TenantContextHolder.runIgnoringTenant(() -> pending.findDue(due.plusMinutes(1),
                org.springframework.data.domain.PageRequest.of(0, 2)));
        assertThat(page).extracting(PendingFileUploadRepository.DueUpload::getTenantId)
                .containsExactly("noisy", "quiet");
        TenantContextHolder.runIgnoringTenant(() -> {
            for (var item : pending.findDue(due.plusMinutes(1), org.springframework.data.domain.PageRequest.of(0, 10))) {
                TenantContextHolder.runAsTenant(item.getTenantId(), () -> uploads.publish(item.getFileId()));
            }
        });
    }

    @Test
    @DisplayName("已耗尽自动恢复的暂存文件在租户永久关闭后应自动转入保留态并使耗尽指标归零")
    void shouldRetainAlreadyExhaustedUploadsWhenTenantCloses() {
        var properties = new TenantProperties();
        properties.setEnabled(true);
        TenantRuntime.configureForTest(properties);
        Long id = TenantContextHolder.runAsTenant("exhaust-closed", () -> {
            var file = FileMetadata.pendingUpload("bucket", "exhaust-closed/f.txt", "f.txt", 1L, "text/plain", "42");
            Long saved = uploads.reserve(file, new byte[]{1}).getId();
            transaction.executeWithoutResult(tx -> {
                var task = pending.findByFileId(saved).orElseThrow();
                for (int i = 0; i < PendingFileUpload.MAX_RECOVERY_ATTEMPTS; i++) {
                    task.deferRetryUntil(LocalDateTime.now().minusMinutes(1));
                }
            });
            return saved;
        });
        metrics.sample();
        assertThat(meters.get("eagle.file.recovery.exhausted").gauge().value()).isEqualTo(1);
        when(writes.lockAndCheck()).thenReturn(CLOSED);
        recovery.retryPendingUploads();
        metrics.sample();
        assertThat(meters.get("eagle.file.recovery.exhausted").gauge().value()).isZero();
        TenantContextHolder.runAsTenant("exhaust-closed", () -> transaction.executeWithoutResult(tx -> {
            assertThat(pending.findByFileId(id).orElseThrow().getRetainedAt()).isNotNull();
            files.findById(id).orElseThrow().markDeleted();
        }));
    }
}
