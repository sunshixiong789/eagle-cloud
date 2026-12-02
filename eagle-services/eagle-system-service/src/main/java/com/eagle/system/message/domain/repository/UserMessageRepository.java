package com.eagle.system.message.domain.repository;

import com.eagle.system.message.domain.model.UserMessage;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

/**
 * 站内消息仓储。
 *
 * @author sunshixiong
 */
@Repository
public interface UserMessageRepository extends JpaRepository<UserMessage, Long> {

    /**
     * 分页查询指定用户的站内消息，按创建时间倒序排列。
     *
     * @param userId   接收用户 ID
     * @param pageable 分页参数
     * @return 站内消息分页结果
     */
    Page<UserMessage> findByUserIdOrderByCreateTimeDesc(Long userId, Pageable pageable);

    /**
     * 统计指定用户当前未读站内消息数量。
     *
     * @param userId 接收用户 ID
     * @return 未读消息条数
     */
    long countByUserIdAndIsReadFalse(Long userId);

    /**
     * 检查指定业务幂等键是否已生成站内消息，用于消费防重。
     *
     * @param bizKey 业务幂等键
     * @return 已存在时返回 {@code true}
     */
    boolean existsByBizKey(String bizKey);

    /**
     * 将指定用户的全部未读站内消息批量标记为已读。
     *
     * @param userId 接收用户 ID
     * @return 实际更新的记录条数
     */
    @Modifying
    @Query("UPDATE UserMessage m SET m.isRead = true WHERE m.userId = :userId AND m.isRead = false")
    int markAllReadByUserId(@Param("userId") Long userId);
}
