package com.eagle.system.log.application.dto;

import org.springframework.data.domain.Page;

/**
 * 登录日志统计读模型。
 */
public record LoginLogStatsView(
        long todayTotal,
        long todayFail,
        long todayUniqueUsers,
        Page<LoginLogItemView> page
) {
}
