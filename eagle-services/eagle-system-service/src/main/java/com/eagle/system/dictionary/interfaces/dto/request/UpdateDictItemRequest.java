package com.eagle.system.dictionary.interfaces.dto.request;

import com.eagle.system.dictionary.application.command.UpdateDictItemCommand;

/**
 * 更新字典项请求
 * <p>
 * 字段为 null 表示「不修改」。
 */
public record UpdateDictItemRequest(
        String itemValue,
        String name,
        String description,
        Integer sortOrder,
        String remarks
) {
    /** 转换为应用层更新字典项命令。 */
    public UpdateDictItemCommand toCommand() {
        return new UpdateDictItemCommand(itemValue, name, description, sortOrder, remarks);
    }
}
