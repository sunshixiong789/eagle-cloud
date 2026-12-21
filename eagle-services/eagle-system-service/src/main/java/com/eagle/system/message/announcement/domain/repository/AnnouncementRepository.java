package com.eagle.system.message.announcement.domain.repository;

import com.eagle.system.message.announcement.domain.model.Announcement;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/**
 * 公告仓储。
 *
 * @author sunshixiong
 */
@Repository
public interface AnnouncementRepository extends JpaRepository<Announcement, Long> {

    /** 获取当前租户已提交的公告快照代次，尚未变更时返回零。 */
    @Query(value = "select coalesce((select revision from sys_snapshot_revision "
            + "where scope = concat('announcement:', :tenant)), 0)", nativeQuery = true)
    long revision(@Param("tenant") String tenant);

    /** 加载缓存所需的全部活跃公告（未撤回、已发布、未过期），按 publish_time 升序。 */
    @Query("""
            SELECT a FROM Announcement a
            WHERE a.revoked = false
              AND a.publishTime <= :now
              AND (a.expireTime IS NULL OR a.expireTime > :now)
            ORDER BY a.publishTime ASC
            """)
    List<Announcement> findAllActive(@Param("now") LocalDateTime now);

    /** 返回指定时点之后最近的未撤回预约时间，无预约时返回空。 */
    @Query("select min(a.publishTime) from Announcement a where not a.revoked and a.publishTime > :now")
    Optional<LocalDateTime> nextPublication(@Param("now") LocalDateTime now);

    /** 在当前租户内互斥执行到点发布与撤回，找不到公告时返回空。 */
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from Announcement a where a.id = :id")
    Optional<Announcement> lockForPublication(@Param("id") Long id);

    /** 只扫描到点预约的路由标识，游标轮转避免停用租户阻塞后续批次。 */
    @Query("select a.id as id, a.tenantId as tenantId from Announcement a "
            + "where a.publicationPending and a.publishTime <= :now and a.id > :after order by a.id")
    List<DuePublication> findDue(LocalDateTime now, long after, Pageable page);

    /** 预约任务路由，不包含标题和正文。 */
    interface DuePublication {
        /** 返回所属租户。 */
        String getTenantId();

        /** 返回预约公告标识。 */
        Long getId();
    }

    /** 后台分页列表（含已撤回/已过期）。 */
    Page<Announcement> findAllByOrderByPublishTimeDesc(Pageable pageable);
}
