package com.eagle.system.message.domain.repository;

import com.eagle.system.message.domain.model.UserMessage;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Optional;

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
     * 在本事务中串行化同租户、同业务键的首次投递与重投，锁等待失败时交给消费端重试。
     *
     * @param tenant 当前租户，未启用租户隔离时为空串
     * @param bizKey 非空业务键
     * @return 取得事务锁后返回 1
     */
    @Query(value = """
            select 1 from pg_advisory_xact_lock(hashtextextended(
                concat('message-send:', :tenant, ':', :bizKey), 0))
            """, nativeQuery = true)
    int lockDelivery(@Param("tenant") String tenant, @Param("bizKey") String bizKey);

    /**
     * 在当前租户内读取首条投递，用于比对不可变消息内容。读取异常时不允许继续插入。
     *
     * @param bizKey 非空业务键
     * @return 已保存的消息，首次投递返回空
     */
    Optional<UserMessage> findByBizKey(String bizKey);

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
