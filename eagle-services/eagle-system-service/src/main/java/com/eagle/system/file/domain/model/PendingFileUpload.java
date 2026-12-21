package com.eagle.system.file.domain.model;

import com.eagle.datajpa.base.TenantAuditableEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

import java.time.LocalDateTime;

/** 等待写入对象存储的文件内容，元数据发布成功后在同一事务内删除。 */
@Entity
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Table(name = "sys_pending_file_upload", indexes = {
        @Index(name = "uk_pending_file_upload_file_id", columnList = "file_id", unique = true),
        @Index(name = "idx_pending_file_upload_retry", columnList = "retry_at, id")
})
public class PendingFileUpload extends TenantAuditableEntity {

    @Column(nullable = false, updatable = false, comment = "待发布文件 ID")
    private Long fileId;

    @Column(nullable = false, updatable = false, columnDefinition = "bytea", comment = "重试时使用的原始文件内容")
    private byte[] payload;

    @Column(nullable = false, comment = "下次可重试时间")
    private LocalDateTime retryAt;

    public static final int MAX_RECOVERY_ATTEMPTS = 8;

    @Column(nullable = false, comment = "已认领的后台恢复次数，达到上限转人工处理")
    private int recoveryAttempts;

    @Column(comment = "租户永久关闭后转入人工保留的时间")
    private @Nullable LocalDateTime retainedAt;

    public void retain(LocalDateTime now) {
        if (retainedAt == null) {
            retainedAt = now;
        }
    }

    public PendingFileUpload(Long fileId, byte[] payload, LocalDateTime retryAt) {
        this.fileId = fileId;
        this.payload = payload;
        this.retryAt = retryAt;
    }

    public void pauseUntil(LocalDateTime nextCheck) {
        this.retryAt = nextCheck;
    }

    public void deferRetryUntil(LocalDateTime nextAttempt) {
        if (retainedAt != null || recoveryAttempts >= MAX_RECOVERY_ATTEMPTS) {
            throw new IllegalStateException("文件恢复已达到重试上限");
        }
        recoveryAttempts++;
        this.retryAt = nextAttempt;
    }
}
