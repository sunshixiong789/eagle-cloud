package com.eagle.system.dictionary.application.command;

import org.jspecify.annotations.Nullable;

/**
 * 创建字典项命令。
 */
public record CreateDictItemCommand(
        String itemValue,
        String name,
        @Nullable Long parentId,
        @Nullable String description,
        @Nullable Integer sortOrder,
        @Nullable String remarks
) {
}
