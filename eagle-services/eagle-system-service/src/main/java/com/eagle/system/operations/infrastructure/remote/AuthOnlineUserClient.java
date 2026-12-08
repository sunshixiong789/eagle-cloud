package com.eagle.system.operations.infrastructure.remote;

import com.eagle.system.operations.domain.port.OnlineUserSnapshot;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.service.annotation.DeleteExchange;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;

import java.util.List;

/**
 * 运维模块在线会话内部 API 客户端（调 {@code eagle-auth-service} {@code /internal/online-users/**}）。
 */
@HttpExchange("/internal/online-users")
public interface AuthOnlineUserClient {

    /**
     * 列出当前所有在线会话快照。
     *
     * @return 在线用户会话快照列表
     */
    @GetExchange
    List<OnlineUserSnapshot> listOnlineUsers();

    /**
     * 强制指定令牌 ID 对应的在线会话下线并撤销令牌。
     *
     * @param tokenId 访问令牌 JTI 标识
     */
    @DeleteExchange("/{tokenId}")
    void forceLogout(@PathVariable String tokenId);
}
