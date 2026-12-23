package com.eagle.system.file.application.support;

import com.eagle.system.file.domain.port.FileScopePort;
import com.eagle.system.file.config.FileStorageProperties;
import com.eagle.system.file.domain.port.FileWriteGuard;
import com.eagle.system.file.domain.model.FileMetadata;
import com.eagle.system.file.domain.model.PendingFileUpload;
import com.eagle.system.file.domain.model.enums.FileErrorCode;
import com.eagle.system.file.domain.repository.FileMetadataRepository;
import com.eagle.system.file.domain.repository.PendingFileUploadRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Optional;

/** 只在短事务内暂存、认领和发布文件；对象存储调用在事务外执行。 */
@Service
@RequiredArgsConstructor
public class FileUploadTransactions {

    private static final Duration RETRY_INTERVAL = Duration.ofMinutes(5);

    private final FileMetadataRepository files;
    private final PendingFileUploadRepository pending;
    private final FileWriteGuard writes;
    private final FileStorageProperties properties;
    private final FileScopePort scopes;
    private final Clock clock;

    @Transactional(readOnly = true)
    public Location locate(Long id) {
        var file = files.findByIdAndDeletedFalse(id).filter(value -> scopes.current().permits(value))
                .orElseThrow(FileErrorCode.FILE_NOT_FOUND::toNotFoundException);
        return new Location(file.getBucket(), file.getObjectKey(), file.getOriginalName(), file.getContentType(), file.getSize());
    }

    public record Location(String bucket, String key, String name, String contentType, long size) {}

    @Transactional(readOnly = true)
    public void checkRecovery(Long id) {
        if (pending.existsByFileIdAndRecoveryAttemptsGreaterThanEqualAndRetryAtLessThanEqual(
                id, PendingFileUpload.MAX_RECOVERY_ATTEMPTS, LocalDateTime.now(clock))) {
            throw FileErrorCode.RECOVERY_EXHAUSTED.toConflictException();
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public Reservation reserveOnce(FileMetadata metadata, byte[] payload, String key, String digest) {
        String tenant = authorizeReservation(metadata);
        var existing = files.findByTenantIdAndUploadedByAndUploadKeyHash(tenant, metadata.getUploadedBy(), key);
        if (existing.isPresent()) {
            FileMetadata first = existing.get();
            if (!digest.equals(first.getContentHash()) || !metadata.getOriginalName().equals(first.getOriginalName())
                    || !metadata.getContentType().equals(first.getContentType())
                    || files.findUploadStatus(first.getId(), metadata.getUploadedBy()).isEmpty()) {
                throw FileErrorCode.KEY_CONFLICT.toConflictException();
            }
            return new Reservation(first, false);
        }
        metadata.bindUpload(key, digest);
        return new Reservation(save(tenant, metadata, payload), true);
    }

    public record Reservation(FileMetadata file, boolean created) {}

    @Transactional(rollbackFor = Exception.class)
    public FileMetadata reserve(FileMetadata metadata, byte[] payload) {
        return save(authorizeReservation(metadata), metadata, payload);
    }

    private String authorizeReservation(FileMetadata metadata) {
        String tenant = writes.lockForReservation();
        // 与回执、下载共用同一范围。包括同键重试，先鉴权再查询已存在的文件。
        if (!scopes.current().permitsUploader(tenant, metadata.getUploadedBy())) {
            throw FileErrorCode.FILE_ACCESS_DENIED.toForbiddenException();
        }
        return tenant;
    }

    private FileMetadata save(String tenant, FileMetadata metadata, byte[] payload) {
        if (files.reservedBytes(tenant) > Math.multiplyExact(properties.getTenantQuotaMb(), 1048576L) - payload.length) {
            throw FileErrorCode.STORAGE_QUOTA.toConflictException();
        }
        FileMetadata saved = files.save(metadata);
        pending.save(new PendingFileUpload(saved.getId(), payload, LocalDateTime.now(clock).plus(RETRY_INTERVAL)));
        return saved;
    }

    @Transactional(rollbackFor = Exception.class)
    public Optional<Upload> claim(Long id) {
        var state = writes.lockAndCheck();
        LocalDateTime now = LocalDateTime.now(clock);
        if (state == FileWriteGuard.State.CLOSED) {
            retain(id);
            return Optional.empty();
        }
        if (state != FileWriteGuard.State.WRITABLE) {
            // 只更新调度时间，避免冻结租户占满扫描窗口，也不消耗恢复次数。
            pending.findByFileId(id).filter(task -> task.getRetainedAt() == null && !task.getRetryAt().isAfter(now))
                    .ifPresent(task -> task.pauseUntil(now.plus(RETRY_INTERVAL)));
            return Optional.empty();
        }
        return pending.findByFileId(id)
                .filter(task -> task.getRecoveryAttempts() < PendingFileUpload.MAX_RECOVERY_ATTEMPTS
                        && task.getRetainedAt() == null && !task.getRetryAt().isAfter(now)).map(task -> {
            task.deferRetryUntil(now.plus(RETRY_INTERVAL));
            return new Upload(files.findById(id).orElseThrow(), task.getPayload());
        });
    }

    @Transactional(rollbackFor = Exception.class)
    public Optional<FileMetadata> publish(Long id) {
        // 暂存已提交。停用或过期只阻止本次发布，恢复任务仍持有同一文件。
        var state = writes.lockAndCheck();
        if (state == FileWriteGuard.State.CLOSED) {
            retain(id);
            return Optional.empty();
        }
        if (state != FileWriteGuard.State.WRITABLE) {
            return Optional.empty();
        }
        if (pending.removeForPublication(id) == 0) {
            // 并发重放已发布时只读结果，避免把用户随后软删除的文件重新发布。
            FileMetadata published = files.findByIdAndDeletedFalse(id)
                    .orElseThrow(FileErrorCode.FILE_NOT_FOUND::toNotFoundException);
            return Optional.of(published);
        }
        FileMetadata metadata = files.findById(id).orElseThrow();
        metadata.publishUpload();
        return Optional.of(metadata);
    }

    /** 租户永久关闭后将已耗尽重试的暂存记录转入保留态，避免指标持续告警。 */
    @Transactional(rollbackFor = Exception.class)
    public void retainIfClosed(Long id) {
        if (writes.lockAndCheck() == FileWriteGuard.State.CLOSED) {
            retain(id);
        }
    }

    private void retain(Long id) {
        pending.findByFileId(id).ifPresent(task -> task.retain(LocalDateTime.now(clock)));
    }

    public record Upload(FileMetadata metadata, byte[] payload) {}
}
