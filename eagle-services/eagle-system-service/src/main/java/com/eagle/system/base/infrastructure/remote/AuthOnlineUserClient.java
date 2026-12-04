package com.eagle.system.base.infrastructure.remote;

import com.eagle.system.base.infrastructure.remote.dto.AccountBatchRequest;
import com.eagle.system.operations.domain.port.OnlineUserSnapshot;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.service.annotation.DeleteExchange;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;
import org.springframework.web.service.annotation.PostExchange;

import java.util.List;
import java.util.Set;

/**
 * 在线用户内部 API 客户端(调 auth-service /internal/online-users/**)。
 * <p>
 * 由 {@code RemoteClientConfiguration} 绑定 system-to-auth 服务身份。
 */
@HttpExchange("/internal/online-users")
public interface AuthOnlineUserClient {

    /** 列出所有在线用户。 */
    @GetExchange
    List<OnlineUserSnapshot> listOnlineUsers();

    /** 反查某账号当前所有在线 JTI(空集合 = 未在线)。 */
    @GetExchange("/by-account/{accountId}")
    List<String> listJtisByAccount(@PathVariable Long accountId);

    /**
     * 批量筛选当前在线的账号 ID 集合。
     *
     * @param request 包含账号 ID 集合的批量请求
     * @return 当前在线的账号 ID 子集
     */
    @PostExchange("/online-account-ids")
    Set<Long> findOnlineAccountIds(@RequestBody AccountBatchRequest request);

    /** 强制下线指定 token。 */
    @DeleteExchange("/{tokenId}")
    void forceLogout(@PathVariable String tokenId);
}
