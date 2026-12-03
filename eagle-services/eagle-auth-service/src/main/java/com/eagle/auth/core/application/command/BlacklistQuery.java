package com.eagle.auth.core.application.command;

import com.eagle.auth.core.domain.model.enums.BlacklistType;
import org.jspecify.annotations.Nullable;

/**
 * 黑名单查询参数
 *
 * @author sunshixiong
 */
public record BlacklistQuery(@Nullable BlacklistType type, @Nullable String value) {
}
