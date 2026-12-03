package com.eagle.auth.core.domain.event;

import org.jspecify.annotations.Nullable;

/**
 * 账号已解冻事件
 *
 * @author sunshixiong
 */
public record AccountUnfrozenEvent(
        Long accountId,
        String username,
        Source source,
        @Nullable Long operatorId) {

    public enum Source {
        /**
         * 管理员显式解冻
         */
        ADMIN,
        /**
         * 到期自动解冻
         */
        AUTO
    }
}
