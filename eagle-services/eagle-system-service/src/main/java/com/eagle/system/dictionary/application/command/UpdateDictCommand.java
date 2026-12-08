package com.eagle.system.dictionary.application.command;

import org.jspecify.annotations.Nullable;

/**
 * 更新字典命令（字段为 {@code null} 表示不修改）。
 */
public record UpdateDictCommand(
        @Nullable String dictName,
        @Nullable String description,
        @Nullable String remarks
) {
}
