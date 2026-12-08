package com.eagle.system.dictionary.application.command;

import org.jspecify.annotations.Nullable;

/**
 * 创建字典命令。
 */
public record CreateDictCommand(
        String dictType,
        String dictName,
        @Nullable String description,
        @Nullable String remarks
) {
}
