package com.eagle.auth.core.application.command;

import com.eagle.auth.core.domain.model.enums.BlacklistType;
import org.jspecify.annotations.Nullable;

import java.time.LocalDateTime;

/**
 * 添加黑名单命令
 *
 * @author sunshixiong
 */
public record AddBlacklistCommand(
        BlacklistType type,
        String value,
        @Nullable String reason,
        @Nullable LocalDateTime expiresAt,
        @Nullable Long operatorId,
        @Nullable String operatorName) {
}
