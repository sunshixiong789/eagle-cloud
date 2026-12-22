package com.eagle.system.userrole.infrastructure.remote;

import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;
import org.springframework.web.service.annotation.PostExchange;

import java.util.List;
import java.util.Set;

/**
 * 用户角色域专用的在线状态内部 API 客户端（调 {@code eagle-auth-service} {@code /internal/online-users/**}）。
 */
@HttpExchange("/internal/online-users")
public interface AuthUserOnlineClient {

    /**
     * 反查指定账号当前所有在线令牌 JTI 列表。
     *
     * @param accountId 认证账号 ID
     * @return 在线令牌 JTI 列表（空列表表示当前离线）
     */
    @GetExchange("/by-account/{accountId}")
    List<String> listJtisByAccount(@PathVariable Long accountId);

    /**
     * 批量筛选当前处于在线状态的账号 ID 集合。
     *
     * @param request 包含账号 ID 集合的批量请求
     * @return 当前在线的账号 ID 子集
     */
    @PostExchange("/online-account-ids")
    Set<Long> findOnlineAccountIds(@RequestBody AccountBatchRequest request);

    /**
     * 仅查询指定租户中的有效在线会话，失败时不得重试全局接口。
     *
     * @param tenant 当前可信租户
     * @param request 本页账号分片
     * @return 该租户内在线的账号子集
     */
    @PostExchange("/tenant-account-ids")
    Set<Long> findTenantOnlineAccountIds(@RequestParam String tenant, @RequestBody AccountBatchRequest request);
}
