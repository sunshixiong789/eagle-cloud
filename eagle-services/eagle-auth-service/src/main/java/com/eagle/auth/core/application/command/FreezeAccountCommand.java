package com.eagle.auth.core.application.command;

import com.eagle.auth.core.domain.model.enums.FreezeReason;
import org.jspecify.annotations.Nullable;

import java.time.LocalDateTime;

/**
 * 冻结账号命令
 *
 * @author sunshixiong
 */
public record FreezeAccountCommand(
        FreezeReason reason,
        @Nullable LocalDateTime freezeUntil,
        @Nullable String remark,
        @Nullable Long operatorId,
        String operatorName) {
}
