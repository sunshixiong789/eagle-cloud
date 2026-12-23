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
import org.jspecify.annotations.Nullable;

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
     * 按租户轮流获取到期任务的路由信息，扫描时不加载文件内容。
     * @param now 到期时间上界
     * @param page 批次上限
     * @return 租户与文件标识
     */
    @Query("select p.tenantId as tenantId, p.fileId as fileId from PendingFileUpload p "
            + "where p.retainedAt is null and p.retryAt <= :now and p.recoveryAttempts < " + PendingFileUpload.MAX_RECOVERY_ATTEMPTS
            + " order by row_number() over (partition by p.tenantId order by p.retryAt, p.id), p.retryAt, p.id")
    List<DueUpload> findDue(LocalDateTime now, Pageable page);

    /**
     * 查询已耗尽自动恢复但尚未归档保留的任务路由信息，供租户永久关闭时收口。
     *
     * @param now 到期时间上界
     * @param page 批次上限
     * @return 租户与文件标识
     */
    @Query("select p.tenantId as tenantId, p.fileId as fileId from PendingFileUpload p "
            + "where p.retainedAt is null and p.retryAt <= :now and p.recoveryAttempts >= " + PendingFileUpload.MAX_RECOVERY_ATTEMPTS
            + " order by p.retryAt, p.id")
    List<DueUpload> findExhaustedDue(LocalDateTime now, Pageable page);

    /**
     * 原子移除暂存内容，同一事务内发布对应文件。
     * @param fileId 当前租户文件 ID
     * @return 移除行数，零表示已经发布
     */
    @Modifying
    @Query("delete from PendingFileUpload p where p.fileId = :fileId and p.retainedAt is null")
    int removeForPublication(Long fileId);

    /** 后台恢复任务的租户路由信息。 */
    interface DueUpload {

        /** 返回文件所属租户。 */
        String getTenantId();

        /** 返回待发布文件的 ID。 */
        Long getFileId();
    }

    /** 最后一次认领的租约到期且仍未发布时才需要人工处理。 */
    boolean existsByFileIdAndRecoveryAttemptsGreaterThanEqualAndRetryAtLessThanEqual(
            Long fileId, int attempts, LocalDateTime now);

    /** 返回耗尽数与最早暂存时间，跨租户扫描不读取载荷。 */
    @Query("select count(p) as total, min(p.createTime) as oldest from PendingFileUpload p "
            + "where p.retainedAt is null and p.retryAt <= :now and p.recoveryAttempts >= "
            + PendingFileUpload.MAX_RECOVERY_ATTEMPTS)
    Backlog exhausted(LocalDateTime now);

    /** 共享数据库的恢复积压快照。 */
    interface Backlog {
        /** 返回耗尽任务数。 */
        long getTotal();

        /** 返回最早暂存时间，积压为空时返回空值。 */
        @Nullable LocalDateTime getOldest();
    }
}
