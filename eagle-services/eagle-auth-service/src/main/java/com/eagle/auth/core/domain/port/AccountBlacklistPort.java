package com.eagle.auth.core.domain.port;

import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * 账号黑名单查询端口。
 */
public interface AccountBlacklistPort {

    /**
     * 查询账号当前生效的黑名单记录。
     *
     * @param accountId 认证账号 ID
     * @return 生效黑名单信息
     */
    Optional<AccountBlacklistInfo> findAccountBlacklist(Long accountId);

    /**
     * 批量查询多个账号当前生效的黑名单记录。
     *
     * @param accountIds 认证账号 ID 集合
     * @return 生效黑名单信息列表（未命中或已过期的账号不返回）
     */
    List<AccountBlacklistInfo> findAccountBlacklists(Set<Long> accountIds);
}
