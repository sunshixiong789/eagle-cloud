package com.eagle.system.dictionary.application.command;

import org.jspecify.annotations.Nullable;

/**
 * 更新字典项命令（字段为 {@code null} 表示不修改）。
 */
public record UpdateDictItemCommand(
        @Nullable String itemValue,
        @Nullable String name,
        @Nullable String description,
        @Nullable Integer sortOrder,
        @Nullable String remarks
) {
}
