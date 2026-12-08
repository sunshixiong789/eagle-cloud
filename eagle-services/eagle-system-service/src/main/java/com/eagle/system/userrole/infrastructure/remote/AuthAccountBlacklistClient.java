package com.eagle.system.userrole.infrastructure.remote;

import com.eagle.system.userrole.domain.port.AccountBlacklistSnapshot;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;
import org.springframework.web.service.annotation.PostExchange;

import java.util.List;

/**
 * 账号黑名单内部 API 客户端（调 {@code eagle-auth-service} {@code /internal/account-blacklist/**}）。
 */
@HttpExchange("/internal/account-blacklist")
public interface AuthAccountBlacklistClient {

    /**
     * 查询指定账号当前生效的黑名单记录（无记录时返回 HTTP 204，body 为 {@code null}）。
     *
     * @param accountId 认证账号 ID
     * @return 含黑名单快照或空体的 HTTP 响应
     */
    @GetExchange("/{accountId}")
    ResponseEntity<AccountBlacklistSnapshot> findByAccountId(@PathVariable Long accountId);

    /**
     * 批量查询多个账号当前生效的黑名单记录。
     *
     * @param request 包含账号 ID 集合的批量请求
     * @return 命中黑名单的账号记录列表
     */
    @PostExchange("/batch")
    List<AccountBlacklistSnapshot> findBatchByAccountIds(@RequestBody AccountBatchRequest request);
}
