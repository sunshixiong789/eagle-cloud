package com.eagle.system.message.announcement.domain.repository;

import com.eagle.system.message.announcement.domain.model.UserAnnouncementCursor;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.Set;

/**
 * 用户公告读位游标仓储。
 *
 * @author sunshixiong
 */
@Repository
public interface UserAnnouncementCursorRepository extends JpaRepository<UserAnnouncementCursor, Long> {

    /**
     * 按用户 ID 查询公告已读位游标。
     *
     * @param userId 用户 ID
     * @return 用户公告读位游标；首次读取前返回 {@link Optional#empty()}
     */
    Optional<UserAnnouncementCursor> findByUserId(Long userId);

    /**
     * 在读游标前串行化同一租户、同一用户的回执写入，包括尚无游标的首次确认。
     * @param tenant 当前租户
     * @param userId 用户标识
     * @return 获取事务锁后返回 1，事务结束自动释放，锁超时抛出数据访问异常
     */
    @Query(value = """
            select 1 from pg_advisory_xact_lock(hashtextextended(
                concat('announcement-receipt:', :tenant, ':', cast(:userId as text)), 0))
            """, nativeQuery = true)
    int lockReceipts(@Param("tenant") String tenant, @Param("userId") Long userId);

    /**
     * 仅返回当前租户中能够确认已撤回或到期的公告，查询失败时回滚本次确认。
     * @param ids 本次合并的公告标识
     * @param now 失效判断时刻
     * @return 已失效的公告标识
     */
    @Query("select a.id from Announcement a where a.id in :ids and (a.revoked = true or a.expireTime <= :now)")
    Set<Long> retiredIds(@Param("ids") Set<Long> ids, @Param("now") LocalDateTime now);
}
