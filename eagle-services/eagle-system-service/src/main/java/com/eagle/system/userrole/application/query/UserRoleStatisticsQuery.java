package com.eagle.system.userrole.application.query;

import java.time.LocalDateTime;

/**
 * 用户与角色模块对外只读规模统计查询接口（Open Host Service）。
 *
 * <p>通过 Spring Modulith Named Interface 向运维统计等模块暴露只读用户与角色数量指标，
 * 避免核心域反向依赖边缘模块端口。</p>
 */
public interface UserRoleStatisticsQuery {

    /**
     * 用户与角色统计快照。
     *
     * @param users        总用户数（认证域不可用时按排除内置管理员的本地用户数兜底）
     * @param newUsers     指定起始时间之后的新增用户数（排除内置管理员）
     * @param roles        系统角色总数
     * @param enabledRoles 启用状态的角色数
     */
    record Counts(long users, long newUsers, long roles, long enabledRoles) {
    }

    /**
     * 统计当前用户与角色规模及指定时间以来的新增用户数。
     *
     * @param since 新增用户统计起始时间（含）
     * @return 用户与角色统计快照
     */
    Counts countSince(LocalDateTime since);
}
