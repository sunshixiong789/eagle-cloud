package com.eagle.system.file.domain.model;

import com.eagle.datajpa.base.TenantAuditableEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/**
 * 文件元数据实体
 * <p>
 * 持有文件在对象存储中的位置（bucket + objectKey）与业务侧的展示信息（原始名、大小、MIME）。
 * 业务表只引用 {@code id}，不直接拼接 OSS URL（满足 {@code eagle-services/docs/oss-minio.md}）。
 *
 * <p>暂存与软删除的文件对旧版读端均不可见。只有存在暂存记录的文件可以发布。
 *
 * @author sunshixiong
 */
@Entity
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Table(name = "sys_file", comment = "文件元数据表",
        uniqueConstraints = {
                @UniqueConstraint(name = "uk_file_bucket_key", columnNames = {"bucket", "object_key"})
        },
        indexes = {
                @Index(name = "idx_file_tenant_uploaded_by", columnList = "tenant_id, uploaded_by")
        })
public class FileMetadata extends TenantAuditableEntity {

    @Column(name = "bucket", nullable = false, updatable = false, length = 64, comment = "存储桶")
    private String bucket;

    @Column(name = "object_key", nullable = false, updatable = false, length = 512,
            comment = "对象 Key（{uploadedBy}/{yyyy/MM/dd}/{uuid}.{ext}）")
    private String objectKey;

    @Column(name = "original_name", length = 255, comment = "上传时的原始文件名")
    private String originalName;

    @Column(name = "size", nullable = false, comment = "字节数")
    private Long size;

    @Column(name = "content_type", length = 128, comment = "MIME 类型")
    private String contentType;

    @Column(name = "md5", length = 32, comment = "文件 MD5（可选）")
    private @Nullable String md5;

    @Column(name = "uploaded_by", length = 64, updatable = false, comment = "上传者用户 ID")
    private String uploadedBy;

    @Column(name = "deleted", nullable = false, comment = "可见性标记（false=可用，true=已删除或等待发布）")
    private boolean deleted;

    @Column(name = "upload_key_hash", length = 64, updatable = false)
    private @Nullable String uploadKeyHash;

    @Column(name = "content_hash", length = 64, updatable = false)
    private @Nullable String contentHash;

    public void bindUpload(String key, String digest) {
        if (!deleted || uploadKeyHash != null) {
            throw new IllegalStateException("只能在首次预留时绑定上传键");
        }
        uploadKeyHash = key;
        contentHash = digest;
    }

    private FileMetadata(String bucket, String objectKey, String originalName,
                         Long size, String contentType, @Nullable String md5, String uploadedBy) {
        this.bucket = bucket;
        this.objectKey = objectKey;
        this.originalName = originalName;
        this.size = size;
        this.contentType = contentType;
        this.md5 = md5;
        this.uploadedBy = uploadedBy;
        this.deleted = false;
    }

    public static FileMetadata create(String bucket, String objectKey,
                                      String originalName, long size, String contentType,
                                      @Nullable String md5, String uploadedBy) {
        return new FileMetadata(bucket, objectKey, originalName, size,
                contentType, md5, uploadedBy);
    }

    public static FileMetadata pendingUpload(String bucket, String key, String name, long size,
                                             String contentType, String uploadedBy) {
        FileMetadata file = create(bucket, key, name, size, contentType, null, uploadedBy);
        file.deleted = true;
        return file;
    }

    public void publishUpload() {
        this.deleted = false;
    }

    public void markDeleted() {
        this.deleted = true;
    }

    public boolean isOwnedBy(String userId) {
        return userId != null && userId.equals(this.uploadedBy);
    }
}
