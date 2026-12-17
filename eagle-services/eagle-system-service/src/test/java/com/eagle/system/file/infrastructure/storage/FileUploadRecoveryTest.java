package com.eagle.system.file.infrastructure.storage;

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
import java.time.LocalDateTime;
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
        when(writes.lockAndCheck()).thenReturn(true);
    }

    @Test
    @DisplayName("预留后冻结使发布回滚，后台延后但不扣次数，解冻后仅发布一次")
    void shouldKeepPendingWhenFrozenBeforePublication() {
        TenantContextHolder.runAsTenant("freeze", () -> {
            var metadata = FileMetadata.pendingUpload("bucket", "freeze/file", "f.txt", 1L, "text/plain", "42");
            Long id = uploads.reserve(metadata, new byte[]{1}).getId();
            org.mockito.Mockito.doThrow(new IllegalStateException("frozen")).doNothing().when(writes).requireWritable();
            assertThatThrownBy(() -> uploads.publish(id)).hasMessage("frozen");
            transaction.executeWithoutResult(tx -> pending.findByFileId(id).orElseThrow()
                    .pauseUntil(LocalDateTime.now().minusMinutes(1)));
            when(writes.lockAndCheck()).thenReturn(false, true);
            assertThat(uploads.claim(id)).isEmpty();
            assertThat(files.findByIdAndDeletedFalse(id)).isEmpty();
            transaction.executeWithoutResult(tx -> {
                var task = pending.findByFileId(id).orElseThrow();
                assertThat(task.getRecoveryAttempts()).isZero();
                assertThat(task.getRetryAt()).isAfter(LocalDateTime.now());
                task.pauseUntil(LocalDateTime.now().minusMinutes(1));
            });
            assertThat(uploads.claim(id)).isPresent();
            assertThat(uploads.publish(id).isDeleted()).isFalse();
            assertThat(uploads.claim(id)).isEmpty();
            transaction.executeWithoutResult(tx -> files.findById(id).orElseThrow().markDeleted());
        });
    }
    @MockitoBean FileScopePort scopes;

    @AfterEach
    void clearTenant() {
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
                assertThat(uploads.publish(id).isDeleted()).isFalse();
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
            assertThat(uploads.publish(id).getId()).isEqualTo(id);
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
            FileUploadRecovery.class})
    static class TestApp {}
}
