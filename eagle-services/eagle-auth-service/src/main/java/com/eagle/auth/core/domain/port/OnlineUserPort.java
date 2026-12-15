package com.eagle.auth.core.domain.port;

import java.util.List;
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

    /**
     * 获取所有在线用户列表。
     *
     * @return 当前在线用户列表（不含已过期的 token）
     */
    List<OnlineUserInfo> listOnlineUsers();

    /**
     * 强制下线：删除 Redis 在线记录并将 JTI 写入黑名单。
     *
     * @param tokenId JWT JTI
     * @throws com.eagle.common.exception.ServiceException 无法确认撤销时抛出，允许重试
     */
    void forceLogout(String tokenId);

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
     * @param accountIds 待检查的账号 ID 集合
     * @return 当前在线的账号 ID 子集
     */
    Set<Long> findOnlineAccountIds(Set<Long> accountIds);
}
