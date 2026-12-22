package com.eagle.system.operations.infrastructure.remote;

import com.eagle.system.operations.domain.port.OnlineUserSnapshot;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.service.annotation.DeleteExchange;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;

import org.springframework.web.bind.annotation.RequestParam;
import com.eagle.system.operations.domain.port.OnlineSessionPort.Page;
import org.jspecify.annotations.Nullable;

/**
 * 运维模块在线会话内部 API 客户端（调 {@code eagle-auth-service} {@code /internal/online-users/**}）。
 */
@HttpExchange("/internal/online-users")
public interface AuthOnlineUserClient {

    /**
     * 获取指定范围内的在线账号页，查询不可用时抛出异常。
     * @param tenant 租户编码，空代表平台
     * @param page 从零开始的页码
     * @param size 每页条数，上限一百
     * @return 在线账号页及总数
     */
    @GetExchange("/page")
    Page page(@RequestParam(required = false) @Nullable String tenant, @RequestParam int page, @RequestParam int size);

    /**
     * 统计在线账号，读取失败不得降级为零。
     * @param tenant 租户编码，空代表平台
     * @return 当前范围的去重人数
     */
    @GetExchange("/count")
    long count(@RequestParam(required = false) @Nullable String tenant);

    /**
     * 查询目标会话归属，读取失败时中止强退。
     * @param tenant 当前租户
     * @param tokenId 目标会话标识
     * @return 是否属于指定租户
     */
    @GetExchange("/belongs")
    boolean belongsTo(@RequestParam String tenant, @RequestParam String tokenId);

    /**
     * 强制指定令牌 ID 对应的在线会话下线并撤销令牌。
     *
     * @param tokenId 访问令牌 JTI 标识
     * @param actorId 已认证的工作人员账号
     * @param requestId 经过入口校验的请求标识
     * @throws RuntimeException 未确认撤销时由调用方处理
     */
    @DeleteExchange("/{tokenId}")
    void forceLogout(@PathVariable String tokenId, @RequestParam long actorId, @RequestParam String requestId);
}
