package com.eagle.system.file.domain.repository;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import java.util.Set;
import com.eagle.system.file.domain.model.FileMetadata;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.Optional;

/**
 * 文件元数据 Repository
 *
 * @author sunshixiong
 */
public interface FileMetadataRepository extends JpaRepository<FileMetadata, Long> {

    /**
     * 按 id 查询未软删除的文件
     */
    Optional<FileMetadata> findByIdAndDeletedFalse(Long id);

    /**
     * 查询可见元数据，上传者还可轮询自己已暂存的文件。
     * @param id 文件 ID
     * @param uploader 当前上传者标识，缺失时仅匹配已发布文件
     * @return 可见元数据，文件已软删除或不可见时为空
     */
    @Query("select f from FileMetadata f where f.id = :id and (f.deleted = false or "
            + "(f.uploadedBy = :uploader and exists (select p.id from PendingFileUpload p where p.fileId = f.id)))")
    Optional<FileMetadata> findUploadStatus(Long id, @Nullable String uploader);
    /**
     * 查询租户可见文件。
     * @param tenantId 目标租户
     * @param page 分页及排序
     * @return 未删除文件页
     */
    Page<FileMetadata> findByTenantIdAndDeletedFalse(String tenantId, Pageable page);

    /**
     * 查询租户内指定上传者的文件。
     * @param tenantId 目标租户
     * @param owners 允许的上传者
     * @param page 分页及排序
     * @return 授权范围内未删除文件页
     */
    Page<FileMetadata> findByTenantIdAndDeletedFalseAndUploadedByIn(String tenantId, Set<String> owners, Pageable page);

    /** 查找同租户同上传者的首次预留，软删除后仍保留键以防误复活。 */
    Optional<FileMetadata> findByTenantIdAndUploadedByAndUploadKeyHash(String tenantId, String uploadedBy, String hash);

    /** 已发布文件和待恢复文件均计入额度，发布前后各只占一次。 */
    @Query("select coalesce(sum(f.size), 0) from FileMetadata f where f.tenantId = :tenantId and "
            + "(f.deleted = false or exists (select p.id from PendingFileUpload p where p.fileId = f.id))")
    long reservedBytes(String tenantId);
}
