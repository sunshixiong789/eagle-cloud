package com.eagle.system.message.announcement.domain.repository;

import com.eagle.system.message.announcement.domain.model.UserAnnouncementCursor;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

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
}
