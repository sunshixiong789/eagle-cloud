package com.eagle.system.userrole.domain.port;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 认证账号只读查询端口（Driven Port）。
 *
 * <p>屏蔽系统域对 {@code eagle-auth-service} 内部 HTTP 接口的直接依赖，提供账号快照、在线状态与黑名单查询契约。</p>
 */
public interface AccountQueryPort {

    /**
     * 按用户名查询认证账号快照。
     *
     * @param username 登录用户名
     * @return 对应的认证账号快照
     */
    AccountSnapshot findByUsername(String username);

    /**
     * 批量按账号 ID 查询认证账号快照。
     *
     * @param accountIds 认证账号 ID 集合
     * @return 匹配到的认证账号快照列表
     */
    List<AccountSnapshot> findAccounts(Set<Long> accountIds);

    /**
     * 统计认证域账号总数。
     *
     * @return 账号总数；下游服务不可用时实现可返回负值，由调用方按本地数据兜底
     */
    long countAccounts();

    /**
     * 判断指定账号当前是否存在有效在线会话。
     *
     * @param accountId 认证账号 ID
     * @return 存在有效会话时返回 {@code true}
     */
    boolean isOnline(Long accountId);

    /**
     * 查询指定账号当前生效的黑名单记录。
     *
     * @param accountId 认证账号 ID
     * @return 生效中的黑名单快照；未命中黑名单或下游非 2xx 响应时返回 {@link Optional#empty()}
     */
    Optional<AccountBlacklistSnapshot> findBlacklist(Long accountId);

    /**
     * 批量查询多个账号当前是否存在有效在线会话。
     *
     * @param accountIds 认证账号 ID 集合
     * @return 当前在线的认证账号 ID 集合
     */
    Set<Long> findOnlineAccountIds(Set<Long> accountIds);

    /**
     * 批量查询多个账号当前生效的黑名单记录。
     *
     * @param accountIds 认证账号 ID 集合
     * @return 认证账号 ID 到黑名单快照的映射（未命中黑名单的账号不包含在结果中）
     */
    Map<Long, AccountBlacklistSnapshot> findBlacklists(Set<Long> accountIds);
}
