package com.eagle.system.file.application.support;

import com.eagle.system.file.domain.model.FileMetadata;
import com.eagle.system.file.domain.model.PendingFileUpload;
import com.eagle.system.file.domain.model.enums.FileErrorCode;
import com.eagle.system.file.domain.repository.FileMetadataRepository;
import com.eagle.system.file.domain.repository.PendingFileUploadRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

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

    @Transactional(rollbackFor = Exception.class)
    public FileMetadata reserve(FileMetadata metadata, byte[] payload) {
        FileMetadata saved = files.save(metadata);
        pending.save(new PendingFileUpload(saved.getId(), payload, LocalDateTime.now().plus(RETRY_INTERVAL)));
        return saved;
    }

    @Transactional(rollbackFor = Exception.class)
    public Optional<Upload> claim(Long id) {
        LocalDateTime now = LocalDateTime.now();
        return pending.findByFileId(id)
                .filter(task -> task.getRecoveryAttempts() < PendingFileUpload.MAX_RECOVERY_ATTEMPTS
                        && !task.getRetryAt().isAfter(now)).map(task -> {
            task.deferRetryUntil(now.plus(RETRY_INTERVAL));
            return new Upload(files.findById(id).orElseThrow(), task.getPayload());
        });
    }

    @Transactional(rollbackFor = Exception.class)
    public FileMetadata publish(Long id) {
        if (pending.removeForPublication(id) == 0) {
            // 并发重放已发布时只读结果，避免把用户随后软删除的文件重新发布。
            return files.findByIdAndDeletedFalse(id).orElseThrow(FileErrorCode.FILE_NOT_FOUND::toNotFoundException);
        }
        FileMetadata metadata = files.findById(id).orElseThrow();
        metadata.publishUpload();
        return metadata;
    }

    public record Upload(FileMetadata metadata, byte[] payload) {}
}
