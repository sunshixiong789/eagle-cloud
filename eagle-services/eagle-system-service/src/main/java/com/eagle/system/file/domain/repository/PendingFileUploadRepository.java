package com.eagle.system.file.domain.repository;

import com.eagle.system.file.domain.model.PendingFileUpload;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/** 暂存上传内容及恢复调度的仓储。 */
public interface PendingFileUploadRepository extends JpaRepository<PendingFileUpload, Long> {

    /**
     * 在当前租户内锁定暂存记录，串行化认领与发布。
     * @param fileId 文件元数据 ID
     * @return 尚未发布的记录，发布完成后为空
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<PendingFileUpload> findByFileId(Long fileId);

    /**
     * 分页获取到期任务的路由信息，扫描时不加载文件内容。
     * @param now 到期时间上界
     * @param page 批次上限
     * @return 租户与文件标识
     */
    @Query("select p.tenantId as tenantId, p.fileId as fileId from PendingFileUpload p "
            + "where p.retryAt <= :now and p.recoveryAttempts < " + PendingFileUpload.MAX_RECOVERY_ATTEMPTS
            + " order by p.retryAt, p.id")
    List<DueUpload> findDue(LocalDateTime now, Pageable page);

    /**
     * 原子移除暂存内容，同一事务内发布对应文件。
     * @param fileId 当前租户文件 ID
     * @return 移除行数，零表示已经发布
     */
    @Modifying
    @Query("delete from PendingFileUpload p where p.fileId = :fileId")
    int removeForPublication(Long fileId);

    /** 后台恢复任务的租户路由信息。 */
    interface DueUpload {

        /** 返回文件所属租户。 */
        String getTenantId();

        /** 返回待发布文件的 ID。 */
        Long getFileId();
    }
}
