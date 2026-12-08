package com.eagle.system.userrole.infrastructure.remote;

import com.eagle.system.userrole.domain.port.AccountSnapshot;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;
import org.springframework.web.service.annotation.PostExchange;

import java.util.List;

/**
 * Account 内部 API 客户端（调 {@code eagle-auth-service} {@code /internal/accounts/**}）。
 *
 * <p>由 {@code UserRoleRemoteClientConfiguration} 绑定 {@code system-to-auth} 服务身份。</p>
 */
@HttpExchange("/internal/accounts")
public interface AuthAccountClient {

    /**
     * 按用户名查询认证账号快照。
     *
     * @param username 登录用户名
     * @return 对应的账号快照；不存在时由 RestClient 错误处理器抛出 {@code NotFoundException}
     */
    @GetExchange("/by-username/{username}")
    AccountSnapshot findByUsername(@PathVariable String username);

    /**
     * 批量查询认证账号快照（不存在的账号 ID 不返回）。
     *
     * @param request 包含账号 ID 集合的批量请求
     * @return 匹配的账号快照列表
     */
    @PostExchange("/batch")
    List<AccountSnapshot> findBatch(@RequestBody AccountBatchRequest request);

    /**
     * 查询认证域全量账号数（权威源）。
     *
     * @return 账号总数
     */
    @GetExchange("/count")
    long count();
}
