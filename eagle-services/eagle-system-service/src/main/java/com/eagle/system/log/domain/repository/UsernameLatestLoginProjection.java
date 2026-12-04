package com.eagle.system.log.domain.repository;

import org.jspecify.annotations.Nullable;

import java.time.LocalDateTime;

/**
 * 按用户名聚合最近一次成功登录时间的 JPQL 投影。
 */
public interface UsernameLatestLoginProjection {

    /**
     * 登录用户名。
     */
    String getUsername();

    /**
     * 最近一次成功登录时间（聚合结果为可空）。
     */
    @Nullable LocalDateTime getLatestLoginAt();
}
