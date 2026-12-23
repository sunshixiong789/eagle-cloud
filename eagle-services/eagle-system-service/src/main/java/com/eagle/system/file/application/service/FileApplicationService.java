package com.eagle.system.file.application.service;

import java.util.Map;
import java.util.HashMap;
import java.util.concurrent.Semaphore;
import org.jspecify.annotations.Nullable;
import com.eagle.system.file.domain.port.FileWriteGuard;
import com.eagle.system.file.domain.port.FileScopePort;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Page;
import com.eagle.common.exception.ServiceException;
import com.eagle.common.tenant.TenantContextErrorCode;
import com.eagle.common.tenant.TenantContextHolder;
import com.eagle.common.tenant.TenantRuntime;
import com.eagle.resource.server.util.SecurityUtils;
import com.eagle.system.file.application.support.FileUploadTransactions;
import com.eagle.system.file.domain.model.FileMetadata;
import com.eagle.system.file.domain.model.enums.FileErrorCode;
import com.eagle.system.file.domain.port.FileStoragePort;
import com.eagle.system.file.domain.repository.FileMetadataRepository;
import com.eagle.system.file.config.FileStorageProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * 文件应用服务
 *
 * <p>编排校验、持久化元数据，并通过 {@link FileStoragePort} 存取文件内容。
 *
 * @author sunshixiong
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FileApplicationService {

    private static final DateTimeFormatter DATE_PATH = DateTimeFormatter.ofPattern("yyyy/MM/dd");

    private final FileMetadataRepository fileRepository;
    private final FileStoragePort storageService;
    private final FileStorageProperties properties;
    private final FileUploadTransactions uploads;
    private final FileScopePort scopes;
    private final FileWriteGuard writes;
    private final Map<String, Integer> inflight = new HashMap<>();
    private final Semaphore memory = new Semaphore(48);

    @Transactional(readOnly = true)
    public Page<FileMetadata> inventory(Pageable page) {
        var scope = scopes.current();
        if (scope.all()) {
            return fileRepository.findByTenantIdAndDeletedFalse(scope.tenantId(), page);
        }
        return scope.owners().isEmpty() ? Page.empty(page)
                : fileRepository.findByTenantIdAndDeletedFalseAndUploadedByIn(scope.tenantId(), scope.owners(), page);
    }

    /**
     * 上传文件。
     *
     * @param file multipart 文件
     * @return 文件元数据及是否等待后台发布
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public UploadReceipt upload(MultipartFile file) {
        return upload(file, null);
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public UploadReceipt upload(MultipartFile file, @Nullable String key) {
        validateFile(file);
        if (key != null && !key.matches("[!-~]{1,128}")) {
            throw FileErrorCode.INVALID_KEY.toDomainException();
        }
        String tenant = TenantRuntime.isEnabled() ? TenantContextHolder.getTenantId() : TenantRuntime.getDefaultTenantId();
        if (tenant == null || tenant.isBlank()) {
            throw TenantContextErrorCode.TENANT_CONTEXT_MISSING.toForbiddenException();
        }
        int permits = Math.min(48, 1 + (int) (file.getSize() / 1048576));
        synchronized (inflight) {
            if (inflight.getOrDefault(tenant, 0) >= 4 || !memory.tryAcquire(permits)) {
                throw FileErrorCode.BUSY.toConflictException();
            }
            inflight.merge(tenant, 1, Integer::sum);
        }
        try {
            return store(file, key);
        } finally {
            synchronized (inflight) {
                inflight.computeIfPresent(tenant, (id, count) -> count == 1 ? null : count - 1);
                memory.release(permits);
            }
        }
    }

    private UploadReceipt store(MultipartFile file, @Nullable String key) {

        String uploadedBy = currentUserId();
        String originalFilename = Objects.requireNonNull(file.getOriginalFilename());
        String objectKey = buildObjectKey(originalFilename, uploadedBy);
        String bucket = properties.getBucket();
        String contentType = resolveContentType(file);

        byte[] payload;
        try {
            payload = file.getBytes();
        } catch (IOException ex) {
            throw FileErrorCode.FILE_UPLOAD_FAILED.toServiceException(ex);
        }
        FileMetadata metadata = FileMetadata.pendingUpload(bucket, objectKey, originalFilename,
                payload.length, contentType, uploadedBy);
        FileMetadata reserved;
        if (key == null) {
            reserved = uploads.reserve(metadata, payload);
        } else {
            var result = uploads.reserveOnce(metadata, payload, digest(key.getBytes(java.nio.charset.StandardCharsets.US_ASCII)),
                    digest(payload));
            reserved = result.file();
            if (!result.created()) {
                if (reserved.isDeleted()) {
                    uploads.checkRecovery(reserved.getId());
                }
                return new UploadReceipt(reserved, reserved.isDeleted());
            }
        }
        try {
            return storeAndPublish(reserved, payload)
                    .map(published -> new UploadReceipt(published, false))
                    .orElseGet(() -> new UploadReceipt(reserved, true));
        } catch (ServiceException | DataAccessException | TransactionException ex) {
            log.warn("文件已暂存，等待后台重试: id={}", reserved.getId(), ex);
            return new UploadReceipt(reserved, true);
        }
    }

    private static String digest(byte[] bytes) {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (java.security.NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    public record UploadReceipt(FileMetadata metadata, boolean pending) {}

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public void retryUpload(Long id) {
        uploads.claim(id).ifPresent(upload -> storeAndPublish(upload.metadata(), upload.payload()));
    }

    private Optional<FileMetadata> storeAndPublish(FileMetadata metadata, byte[] payload) {
        storageService.upload(metadata.getBucket(), metadata.getObjectKey(), new ByteArrayInputStream(payload),
                payload.length, metadata.getContentType());
        return uploads.publish(metadata.getId());
    }

    /**
     * 获取文件下载输入流。调用方负责关闭流。
     *
     * @param id 文件 ID
     * @return 元数据 + 输入流
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public DownloadResource download(Long id) {
        var metadata = uploads.locate(id);
        InputStream input;
        try {
            input = storageService.download(metadata.bucket(), metadata.key());
        } catch (RuntimeException ex) {
            log.error("文件打开失败 id={}, reason={}", id, ex.getClass().getSimpleName());
            throw FileErrorCode.FILE_DOWNLOAD_FAILED.toServiceException(ex);
        }
        return new DownloadResource(metadata, input);
    }

    /**
     * 查询文件元数据
     */
    @Transactional(readOnly = true)
    public UploadReceipt getUploadStatus(Long id) {
        Long userId = SecurityUtils.getCurrentUserId();
        FileMetadata metadata = fileRepository.findUploadStatus(id, userId == null ? null : userId.toString())
                .filter(file -> scopes.current().permits(file))
                .orElseThrow(FileErrorCode.FILE_NOT_FOUND::toNotFoundException);
        if (metadata.isDeleted()) {
            uploads.checkRecovery(id);
        }
        return new UploadReceipt(metadata, metadata.isDeleted());
    }

    /** 租户永久关闭时收口已耗尽自动恢复的暂存上传记录。 */
    public void retainUploadIfTenantClosed(Long id) {
        uploads.retainIfClosed(id);
    }

    /**
     * 软删除文件：所有者或 admin。底层存储延后清理。
     */
    @Transactional(rollbackFor = Exception.class)
    public void delete(Long id) {
        writes.requireWritable();
        FileMetadata metadata = loadOrThrow(id);
        if (!SecurityUtils.hasRole("admin") && !metadata.isOwnedBy(currentUserId())) {
            throw FileErrorCode.FILE_ACCESS_DENIED.toDomainException();
        }
        metadata.markDeleted();
        fileRepository.save(metadata);
        log.info("file soft-deleted: id={}, bucket={}, key={}", id, metadata.getBucket(),
                metadata.getObjectKey());
    }

    private FileMetadata loadOrThrow(Long id) {
        return fileRepository.findByIdAndDeletedFalse(id)
                .filter(file -> scopes.current().permits(file))
                .orElseThrow(FileErrorCode.FILE_NOT_FOUND::toNotFoundException);
    }

    private void validateFile(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw FileErrorCode.FILE_EMPTY.toDomainException();
        }
        if (file.getSize() > properties.getMaxSizeBytes()) {
            throw FileErrorCode.FILE_TOO_LARGE.toDomainException(properties.getMaxSizeMb());
        }
        String original = file.getOriginalFilename();
        if (original == null || original.isBlank() || original.length() > 255 || containsPathTraversal(original)) {
            throw FileErrorCode.INVALID_FILE_NAME.toDomainException();
        }
        String ext = extensionOf(original).toLowerCase();
        Set<String> allowed = properties.getAllowedExtensionsLower();
        if (ext.isEmpty() || !allowed.contains(ext)) {
            throw FileErrorCode.UNSUPPORTED_FILE_TYPE.toDomainException(ext);
        }
    }

    private boolean containsPathTraversal(String name) {
        return name.contains("..") || name.contains("/") || name.contains("\\") || name.contains("\0");
    }

    private String extensionOf(String filename) {
        int dot = filename.lastIndexOf('.');
        return dot >= 0 && dot < filename.length() - 1 ? filename.substring(dot + 1) : "";
    }

    private String buildObjectKey(String originalName, String uploadedBy) {
        String ext = extensionOf(originalName != null ? originalName : "");
        String date = LocalDate.now().format(DATE_PATH);
        String uuid = UUID.randomUUID().toString().replace("-", "");
        String baseKey = ext.isEmpty()
                ? String.format("%s/%s/%s", uploadedBy, date, uuid)
                : String.format("%s/%s/%s.%s", uploadedBy, date, uuid, ext);
        if (!TenantRuntime.isEnabled()) {
            return baseKey;
        }
        String tenantId = TenantContextHolder.getTenantId();
        if (tenantId == null || tenantId.isBlank()) {
            throw TenantContextErrorCode.TENANT_CONTEXT_MISSING.toForbiddenException();
        }
        return tenantId + "/" + baseKey;
    }

    private String resolveContentType(MultipartFile file) {
        String type = file.getContentType();
        return (type == null || type.isBlank() || type.length() > 128) ? "application/octet-stream" : type;
    }

    private String currentUserId() {
        Long id = SecurityUtils.getCurrentUserId();
        if (id == null) {
            throw FileErrorCode.FILE_ACCESS_DENIED.toDomainException();
        }
        return id.toString();
    }

    /**
     * 下载用资源，调用方需关闭 {@link #input}
     */
    public record DownloadResource(FileUploadTransactions.Location metadata, InputStream input) {
        public String filename() {
            String original = metadata.name();
            return original != null && !original.isBlank() ? original : "download";
        }
    }
}
