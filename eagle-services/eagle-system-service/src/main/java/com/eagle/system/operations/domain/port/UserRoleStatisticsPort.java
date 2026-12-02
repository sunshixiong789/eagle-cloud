package com.eagle.system.operations.domain.port;

import java.time.LocalDateTime;

/**
 * 用户与角色规模统计查询端口（Driven Port）。
 *
 * <p>供运维统计模块跨模块获取用户数量与角色数量指标。</p>
 */
public interface UserRoleStatisticsPort {

    /**
     * 用户与角色统计快照。
     *
     * @param users        总用户数（认证域不可用时按排除内置管理员的本地用户数兜底）
     * @param newUsers     指定起始时间之后的新增用户数（排除内置管理员）
     * @param roles        系统角色总数
     * @param enabledRoles 启用状态的角色数
     */
    record Counts(long users, long newUsers, long roles, long enabledRoles) {}

    /**
     * 统计当前用户与角色规模及指定时间以来的新增用户数。
     *
     * @param since 新增用户统计起始时间（含）
     * @return 用户与角色统计快照
     */
    Counts countSince(LocalDateTime since);
}
