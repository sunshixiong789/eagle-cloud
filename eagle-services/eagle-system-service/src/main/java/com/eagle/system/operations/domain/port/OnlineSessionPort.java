package com.eagle.system.operations.domain.port;

import java.util.List;

/**
 * 在线会话查询与强退驱动端口（Driven Port）。
 *
 * <p>由基础设施适配器访问 {@code eagle-auth-service} 内部端点，供运维监控模块管理在线会话。</p>
 */
public interface OnlineSessionPort {

    /**
     * 查询当前所有在线用户的会话快照列表。
     *
     * @return 在线用户会话快照列表
     */
    List<OnlineUserSnapshot> listOnlineUsers();

    /**
     * 强制指定令牌 ID 对应的在线会话下线并撤销令牌。
     *
     * @param tokenId 访问令牌 JTI 标识
     */
    void forceLogout(String tokenId);
}
