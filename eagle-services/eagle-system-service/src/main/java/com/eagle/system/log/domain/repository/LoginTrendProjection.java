package com.eagle.system.log.domain.repository;

import java.time.LocalDate;

/**
 * JPQL GROUP BY date 投影，用于登录趋势查询
 */
public interface LoginTrendProjection {

    /**
     * 统计日期。
     */
    LocalDate getDate();

    /**
     * 当日登录次数。
     */
    Long getCount();
}
