package com.eagle.system.userrole.domain.port;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.Set;

/**
 * 用户最近登录时间只读查询端口（Driven Port）。
 *
 * <p>通过防腐层隔离日志模块的 {@code LogQueries}，避免用户应用服务直接耦合日志查询契约。</p>
 */
public interface LoginHistoryPort {

    /**
     * 批量查询多个用户最近一次成功登录的时间。
     *
     * @param usernames 用户名集合
     * @return 用户名到最近成功登录时间的映射（无成功记录的用户名不包含在结果中）
     */
    Map<String, LocalDateTime> latestSuccessfulLogins(Set<String> usernames);
}
