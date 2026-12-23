package com.eagle.auth.core.domain.port;

import java.util.List;
import org.jspecify.annotations.Nullable;
import java.util.Set;

/**
 * 在线用户管理端口（Driven Port，六边形架构）。
 * <p>
 * 由 {@code auth/infrastructure/adapter/OnlineUserAdapter} 通过 Redis 实现。
 */
public interface OnlineUserPort {

    /**
     * 记录用户登录，将在线用户信息写入 Redis，TTL = {@link OnlineUserInfo#expiresIn()}。
     *
     * @param info 在线用户信息
     */
    void trackLogin(OnlineUserInfo info);

    /** 去重后的会话总数和当前页，每个账号保留最近登录的有效会话。 */
    record Page(int totalCount, List<OnlineUserInfo> users) {}

    /**
     * 按租户读取在线账号，租户为空时使用平台范围。
     * @param tenant 租户编码
     * @param page 从零开始的页码
     * @param size 每页一至一百条
     * @return 同一次读取的总数和当前页，索引不可用时失败
     */
    Page page(@Nullable String tenant, int page, int size);

    /**
     * 统计指定租户或平台去重在线人数。
     * @param tenant 租户编码，为空时统计平台
     * @return 在线人数，读取中断时失败
     */
    long count(@Nullable String tenant);

    /**
     * 校验目标令牌的租户归属。
     * @param tenant 指定租户
     * @param tokenId 目标令牌标识
     * @return 归属一致才返回真，读取中断时失败
     */
    boolean belongsTo(String tenant, String tokenId);

    /**
     * 强制下线：删除 Redis 在线记录并将 JTI 写入黑名单。
     *
     * @param tokenId JWT JTI
     * @throws com.eagle.common.exception.ServiceException 无法确认撤销时抛出，允许重试
     */
    void forceLogout(String tokenId);

    /**
     * 将工作人员强退与授权删除审计关联。
     * @param tokenId 会话标识
     * @param actorId 操作账号
     * @param requestId 来源请求标识
     * @throws IllegalStateException 无审计能力时拒绝执行
     */
    default void forceLogoutByStaff(String tokenId, long actorId, String requestId) {
        throw new IllegalStateException("未装配可审计的会话撤销服务");
    }

    /**
     * 将用户主动登出与授权删除审计及后台补偿元数据关联。
     *
     * @param tokenId 会话标识
     * @param actorId 操作账号标识，可为空
     * @param requestId 来源请求标识，可为空
     * @throws com.eagle.common.exception.ServiceException 无法确认撤销时抛出，允许重试
     */
    default void forceLogoutByUser(String tokenId, @Nullable Object actorId, @Nullable String requestId) {
        forceLogout(tokenId);
    }

    /**
     * 检查 JWT JTI 是否已被加入黑名单（token 已被吊销）。
     *
     * @param jti JWT JTI
     * @return {@code true} 表示 token 已失效
     */
    boolean isBlacklisted(String jti);

    /**
     * 反查某账号当前所有在线 JTI。
     *
     * @param accountId 账号 ID
     * @return JTI 列表（空集合表示未在线）
     */
    List<String> listJtisByAccount(Long accountId);

    /**
     * 批量筛选当前存在有效在线会话的账号 ID 集合。
     *
     * @param tenant 可信上下文选定的租户，null 仅用于全局查询
     * @param accountIds 待检查的账号 ID 集合
     * @return 当前在线的账号 ID 子集
     */
    Set<Long> findOnlineAccountIds(@Nullable String tenant, Set<Long> accountIds);
}
