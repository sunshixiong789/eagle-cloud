package com.eagle.system.operations.domain.port;

import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * 在线会话查询与强退驱动端口（Driven Port）。
 *
 * <p>由基础设施适配器访问 {@code eagle-auth-service} 内部端点，供运维监控模块管理在线会话。</p>
 */
public interface OnlineSessionPort {

    /** 去重后的在线人数和当前页，按有效会话最近登录时间选择账号代表。 */
    record Page(int totalCount, List<OnlineUserSnapshot> users) {}

    /**
     * 获取指定范围内的在线账号页，查询不可用时抛出异常。
     * @param tenant 租户编码，空代表平台
     * @param page 从零开始的页码
     * @param size 每页条数，上限一百
     * @return 在线账号页及总数
     */
    Page page(@Nullable String tenant, int page, int size);

    /**
     * 统计在线账号，读取失败不得降级为零。
     * @param tenant 租户编码，空代表平台
     * @return 当前范围的去重人数
     */
    long count(@Nullable String tenant);

    /**
     * 查询目标会话归属，读取失败时中止强退。
     * @param tenant 当前租户
     * @param tokenId 目标会话标识
     * @return 是否属于指定租户
     */
    boolean belongsTo(String tenant, String tokenId);

    /**
     * 强制指定令牌 ID 对应的在线会话下线并撤销令牌。
     *
     * @param tokenId 访问令牌 JTI 标识
     */
    void forceLogout(String tokenId);
}
